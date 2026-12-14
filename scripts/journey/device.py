"""The phone the Android participant drives (attnd-web docs/system/journey.md → Participant protocol).

`Adb`: a real emulator or device through adb (install, `pm clear`, the CI device id, App Links, `am start`,
`uiautomator dump`, taps, typing, `screencap`). `DryPhone`: a stand-in with no adb (JOURNEY_DRY=1) that joins and reads
the event through the attendees' API v2 the way the app does and shows the same texts, so the participant's flow, the
run protocol and its checks can be tried where no emulator runs (a cloud sandbox without KVM). Standard library only.
"""
import os
import re
import shlex
import struct
import subprocess
import time
import zlib
from datetime import datetime
from urllib.parse import unquote, urlsplit
from xml.etree import ElementTree
from xml.sax.saxutils import escape
from zoneinfo import ZoneInfo

ACTIVITY = 'com.arcu.attnd.MainActivity'
DEV_HOSTS = ('attnd.app', 'dev.attnd.app')  # JoinLinks.parseJoinCode / PlanShare.LINK_HOSTS
GRANTS = ('android.permission.POST_NOTIFICATIONS', 'android.permission.ACCESS_FINE_LOCATION',
          'android.permission.ACCESS_COARSE_LOCATION')
TAB_TITLES = {'map': 'Map', 'locations': 'Places', 'schedule': 'Schedule', 'flyer': 'Flyer',
              'notifications': 'Updates'}  # TabLayout.kt (the Locations tab is titled "Places")


class Node:
    """One node of a `uiautomator dump` (or of the dry phone's screen)."""

    def __init__(self, text='', desc='', rid='', bounds=(0, 0, 0, 0), selected=False, parent=None, action=None,
                 cls=''):
        self.text, self.desc, self.rid, self.bounds = text, desc, rid, bounds
        self.selected, self.parent, self.action, self.cls = selected, parent, action, cls

    @property
    def editable(self):
        """A text field (the tab's search field): it holds the typed query, which can be a row's whole name."""
        return self.cls.endswith('EditText')

    @property
    def label(self):
        return self.text or self.desc

    @property
    def center(self):
        x1, y1, x2, y2 = self.bounds
        return (x1 + x2) // 2, (y1 + y2) // 2

    def is_selected(self):
        node = self
        while node is not None:
            if node.selected:
                return True
            node = node.parent
        return False

    def __repr__(self):
        return f'Node({self.label!r} {self.bounds})'


class Screen:
    """A dump: its nodes and the screen's height (the bottom navigation bar's labels sit in its last 10 %)."""

    def __init__(self, nodes, height):
        self.nodes, self.height = nodes, height or 1

    def texts(self):
        return [n.label for n in self.nodes if n.label]

    def blob(self):
        return '\n'.join(self.texts())

    def has(self, needle):
        needle = needle.lower()
        return any(needle in t.lower() for t in self.texts())

    def has_row(self, needle):
        """[has], outside text fields (a search field holding the typed name isn't the row)."""
        needle = needle.lower()
        return any(needle in (n.label or '').lower() for n in self.nodes if not n.editable)

    def find(self, needle, *, exact=False, desc_only=False, rows=False):
        """The first node whose text (or description) is / contains `needle`. `rows`: never a text field, so a search
        that typed a row's whole name finds (and taps) the row, not the field holding the query."""
        needle = needle.lower()
        for n in self.nodes:
            if rows and n.editable:
                continue
            for value in ((n.desc,) if desc_only else (n.text, n.desc)):
                v = (value or '').lower()
                if v and (v == needle if exact else needle in v):
                    return n
        return None

    def nav_labels(self):
        """The bottom navigation bar's labels (texts whose top is in the bottom 10 % of the screen)."""
        return [n.text for n in self.nodes if n.text and n.bounds[1] >= self.height * 0.9]

    def nav(self, label):
        return next((n for n in self.nodes if n.text == label and n.bounds[1] >= self.height * 0.9), None)


def parse_dump(xml):
    root = ElementTree.fromstring(xml)
    nodes, height = [], 0

    def walk(el, parent):
        nonlocal height
        for child in el:
            if child.tag != 'node':
                continue
            m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', child.get('bounds', ''))
            bounds = tuple(int(v) for v in m.groups()) if m else (0, 0, 0, 0)
            height = max(height, bounds[3])
            node = Node(text=child.get('text', ''), desc=child.get('content-desc', ''),
                        rid=child.get('resource-id', ''), bounds=bounds,
                        selected=child.get('selected') == 'true', parent=parent, cls=child.get('class', ''))
            nodes.append(node)
            walk(child, node)
    walk(root, None)
    return Screen(nodes, height)


def png_pixels(data):
    """(width, height, rows of RGB tuples) of an 8-bit non-interlaced RGB / RGBA PNG (what screencap writes)."""
    if data[:8] != b'\x89PNG\r\n\x1a\n':
        raise ValueError('not a PNG')
    pos, idat, width = 8, b'', 0
    while pos < len(data):
        length, kind = struct.unpack('>I4s', data[pos:pos + 8])
        chunk = data[pos + 8:pos + 8 + length]
        if kind == b'IHDR':
            width, height, depth, color, _, _, interlace = struct.unpack('>IIBBBBB', chunk)
            if depth != 8 or color not in (2, 6) or interlace:
                raise ValueError(f'unsupported PNG (depth {depth}, colour type {color}, interlace {interlace})')
            bpp = 4 if color == 6 else 3
        elif kind == b'IDAT':
            idat += chunk
        pos += 12 + length
    raw, stride, rows, prev = zlib.decompress(idat), width * bpp, [], bytearray(width * bpp)
    for y in range(height):
        f, line = raw[y * (stride + 1)], bytearray(raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        for i in range(stride):
            a = line[i - bpp] if i >= bpp else 0
            b, c = prev[i], prev[i - bpp] if i >= bpp else 0
            if f == 1:
                line[i] = (line[i] + a) & 0xFF
            elif f == 2:
                line[i] = (line[i] + b) & 0xFF
            elif f == 3:
                line[i] = (line[i] + (a + b) // 2) & 0xFF
            elif f == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[i] = (line[i] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 0xFF
        rows.append([tuple(line[x * bpp:x * bpp + 3]) for x in range(width)])
        prev = line
    return width, height, rows


def colour_pixels(path, hex_colour, tolerance=14, step=2):
    """How many pixels of the screenshot (every `step`th in each direction) are within `tolerance` of the colour."""
    want = tuple(int(hex_colour.lstrip('#')[i:i + 2], 16) for i in (0, 2, 4))
    with open(path, 'rb') as fh:
        _, _, rows = png_pixels(fh.read())
    return sum(1 for row in rows[::step] for px in row[::step]
               if all(abs(px[i] - want[i]) <= tolerance for i in range(3)))


def join_code(url):
    """The event code of a join link the app reads (JoinLinks.parseJoinCode), else None."""
    parts = urlsplit(url)
    host = (parts.hostname or '').lower().removeprefix('www.')
    segments = [s for s in parts.path.split('/') if s]
    if parts.scheme != 'https' or host not in DEV_HOSTS or len(segments) < 2 or segments[0] != 'join':
        return None
    return unquote(segments[1])


# ---------------------------------------------------------------------------
# A real phone through adb
# ---------------------------------------------------------------------------

class Adb:
    def __init__(self, package, adb=None, serial=None, api_key=''):
        self.package = package
        # Written into the device file with the device id (DevicePrefs.journeyApiKey): journey.yml builds the APK
        # without a key, so neither the APK nor the Gradle caches it keeps hold one. Never printed.
        self.api_key = api_key
        home = os.getenv('ANDROID_HOME') or os.getenv('ANDROID_SDK_ROOT') or ''
        self.adb = adb or (os.path.join(home, 'platform-tools', 'adb') if home else 'adb')
        self.base = [self.adb] + (['-s', serial] if serial else [])

    def run(self, *args, timeout=60, check=True, stdin=None):
        proc = subprocess.run(self.base + list(args), capture_output=True, timeout=timeout, input=stdin)
        if check and proc.returncode != 0:
            raise RuntimeError(f'adb {" ".join(args[:3])}: exit {proc.returncode} '
                               f'{proc.stderr.decode(errors="replace")[:300]}')
        return proc.stdout.decode(errors='replace')

    def sh(self, *args, timeout=60, check=True):
        """A device shell command, each argument quoted for the device's shell."""
        return self.run('shell', ' '.join(shlex.quote(str(a)) for a in args), timeout=timeout, check=check)

    # -- the app ------------------------------------------------------------
    def install(self, apk):
        out = self.run('install', '-r', '-t', apk, timeout=300)
        version = re.search(r'versionName=(\S+)', self.sh('dumpsys', 'package', self.package))
        return {'install': out.strip().splitlines()[-1] if out.strip() else '', 'version': version.group(1)
                if version else ''}

    def prepare(self):
        """Quiet, predictable device state: no animations, screen on, unlocked, light mode, dev.attnd.app's links
        approved for the app (the user's "Open supported links": a debug build can't be verified)."""
        for args in (('settings', 'put', 'global', 'window_animation_scale', '0'),
                     ('settings', 'put', 'global', 'transition_animation_scale', '0'),
                     ('settings', 'put', 'global', 'animator_duration_scale', '0'),
                     ('settings', 'put', 'system', 'screen_off_timeout', '1800000'),
                     ('cmd', 'uimode', 'night', 'no'), ('svc', 'power', 'stayon', 'true'),
                     ('input', 'keyevent', 'KEYCODE_WAKEUP'), ('wm', 'dismiss-keyguard')):
            self.sh(*args, check=False)
        self.approve_links()

    def approve_links(self):
        """dev.attnd.app for the app: a debug build can't pass verification, so the shell marks the domain approved
        (`pm set-app-links … 2`, STATE_APPROVED) and the user's "Open supported links" choice on. Returns what
        `pm get-app-links` then says, for the step's facts."""
        self.sh('pm', 'set-app-links', '--package', self.package, '2', 'dev.attnd.app', check=False)
        self.sh('pm', 'set-app-links-user-selection', '--user', '0', '--package', self.package, 'true',
                'dev.attnd.app', check=False)
        out = self.sh('pm', 'get-app-links', self.package, check=False)
        out += self.sh('pm', 'get-app-links', '--user', '0', self.package, check=False)
        state = ' '.join(line.strip() for line in out.splitlines() if 'dev.attnd.app' in line or 'Selection' in line)
        print(f'  app links: {state[:300] or out.strip()[:300]}', flush=True)
        return state[:200]

    def fresh(self, device_id):
        """A first launch: the app's data cleared, permissions granted (no system dialogs), and the CI device id
        written where the app keeps it (DevicePrefs: `attnd_device.xml`, read before anything is sent), with the dev
        server's static key for a build that has none (`journey_api_key`, debug builds only)."""
        self.sh('input', 'keyevent', 'KEYCODE_HOME', check=False)  # a chooser or browser left by a link
        self.sh('am', 'force-stop', self.package, check=False)
        self.sh('pm', 'clear', self.package)
        for perm in GRANTS:
            self.sh('pm', 'grant', self.package, perm, check=False)
        self.links = self.approve_links()
        key = (f'    <string name="journey_api_key">{escape(self.api_key)}</string>\n' if self.api_key else '')
        xml = ('<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map>\n'
               f'    <string name="device_id">{device_id}</string>\n{key}</map>\n')
        last = ''
        for _ in range(8):  # right after `pm clear` (and the package-changed broadcasts) run-as can refuse a moment
            write = subprocess.run(self.base + ['exec-in', f"run-as {self.package} sh -c 'mkdir -p shared_prefs && "
                                                           f"cat > shared_prefs/attnd_device.xml'"],
                                   input=xml.encode(), capture_output=True, timeout=60)
            got = subprocess.run(self.base + ['exec-out', f'run-as {self.package} cat shared_prefs/attnd_device.xml'],
                                 capture_output=True, timeout=60)
            if device_id in got.stdout.decode(errors='replace'):
                return
            last = (write.stdout + write.stderr + got.stdout + got.stderr).decode(errors='replace').strip()
            if self.api_key:
                last = last.replace(self.api_key, '***')
            time.sleep(1.5)
        raise RuntimeError(f'the CI device id was not written: {last[:200]}')

    def resolve(self, url):
        """The activity a browsable VIEW of `url` resolves to, or '' (as a tap on the link would)."""
        out = self.sh('pm', 'resolve-activity', '--brief', '-a', 'android.intent.action.VIEW',
                      '-c', 'android.intent.category.BROWSABLE', '-d', url, check=False).strip().splitlines()
        return out[-1].strip() if out and '/' in out[-1] else ''

    def view(self, url, package=None):
        return bool(self.open_link(url, package))

    def open_link(self, url, package=None):
        """`am start -W` a browsable VIEW of `url` (as a tap on the link): the activity that opened it, or ''."""
        args = ['am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-c', 'android.intent.category.BROWSABLE',
                '-d', url] + (['-p', package] if package else [])
        out = self.sh(*args, check=False)
        if 'Error' in out or 'unable to resolve' in out.lower():
            return ''
        m = re.search(r'^Activity: (\S+)', out, re.M)
        return m.group(1) if m else 'unknown'

    def start_uri(self, uri):
        """`am start <intent: URI>`: what Chrome does with an `intent://…#Intent;…;end` link."""
        out = self.sh('am', 'start', '-W', uri, check=False)
        return 'Error' not in out and 'unable to resolve' not in out.lower()

    def launch(self):
        self.sh('am', 'start', '-W', '-n', f'{self.package}/{ACTIVITY}', check=False)

    # -- the screen ---------------------------------------------------------
    def dump(self):
        """The screen's hierarchy: dump and read it in one adb call (the old file removed first, so a failed dump
        never returns the previous screen)."""
        last = ''
        for _ in range(4):
            out = self.run('exec-out', 'rm -f /sdcard/journey-ui.xml; uiautomator dump /sdcard/journey-ui.xml; '
                                       'cat /sdcard/journey-ui.xml 2> /dev/null', check=False, timeout=60)
            start = out.find('<?xml') if '<?xml' in out else out.find('<hierarchy')
            if start >= 0 and '</hierarchy>' in out:
                return parse_dump(out[start:out.rindex('</hierarchy>') + len('</hierarchy>')])
            last = out.strip()
            time.sleep(1.5)  # "could not get idle state": an animation is running
        raise RuntimeError(f'uiautomator dump failed: {last[:200]}')

    def tap(self, node):
        x, y = node.center
        self.sh('input', 'tap', x, y)
        time.sleep(1.2)

    def type_text(self, text):
        self.sh('input', 'keyevent', 'KEYCODE_MOVE_END', *(['KEYCODE_DEL'] * 40))
        self.sh('input', 'text', text.replace(' ', '%s'))
        time.sleep(1.5)

    def pull_to_refresh(self, screen):
        h = screen.height
        self.sh('input', 'swipe', 540, int(h * 0.30), 540, int(h * 0.75), 450)
        time.sleep(3)

    def scroll(self, screen, up=False):
        # Nearly half the screen per swipe, slowly (little fling): the screens before and after a swipe overlap by a
        # third of the list's height, so no row and no card's title can pass between two looks.
        h = screen.height
        y1, y2 = (int(h * 0.28), int(h * 0.72)) if up else (int(h * 0.72), int(h * 0.28))
        self.sh('input', 'swipe', 540, y1, 540, y2, 700)
        time.sleep(0.8)

    def applied_version(self):
        """The content_version of the last bundle the app applied (`net.bundle.applied` in its logcat), or None."""
        out = self.run('logcat', '-d', '-s', 'Attnd/net:I', check=False, timeout=30)
        found = re.findall(r'Bundle (\d+) applied', out or '')
        return int(found[-1]) if found else None

    def to_top(self, screen):
        """Back to a list's top: three quick flings up (each travels several screens; one at the top does nothing)."""
        h = screen.height
        for _ in range(3):
            self.sh('input', 'swipe', 540, int(h * 0.30), 540, int(h * 0.80), 60)
        time.sleep(1)

    def back(self):
        self.sh('input', 'keyevent', 'KEYCODE_BACK')
        time.sleep(1)

    def screenshot(self, path):
        try:
            png = subprocess.run(self.base + ['exec-out', 'screencap', '-p'], capture_output=True, timeout=60).stdout
        except Exception as exc:  # a lost screenshot never fails a step
            print(f'  (screenshot failed: {exc})')
            return ''
        if not png.startswith(b'\x89PNG'):
            print('  (screenshot failed: screencap wrote no PNG)')
            return ''
        with open(path, 'wb') as fh:
            fh.write(png)
        return path

    def logcat(self, path):
        with open(path, 'w') as fh:
            fh.write(self.run('logcat', '-d', '-v', 'time', timeout=120, check=False))

    # -- phase 4: notifications, the network ----------------------------------
    def notifications(self):
        """The app's posted notifications (`dumpsys notification --noredact`): [{channel, title, text}], the Live
        Update (channel `live_update`) and pushes' notifications alike."""
        out = self.sh('dumpsys', 'notification', '--noredact', check=False, timeout=60)
        return parse_notifications(out, self.package)

    def network(self, on):
        """The emulator's network off (airplane mode, Wi-Fi and mobile data off) or back on."""
        state = 'disable' if on else 'enable'
        self.sh('cmd', 'connectivity', 'airplane-mode', state, check=False)
        for radio in ('wifi', 'data'):
            self.sh('svc', radio, 'enable' if on else 'disable', check=False)
        time.sleep(3)

    def relaunch(self):
        """The app from cold (as a person reopening it): force-stop, then the launcher activity."""
        self.sh('am', 'force-stop', self.package, check=False)
        self.launch()


def parse_notifications(dumpsys, package):
    """`dumpsys notification --noredact` → the package's notifications: [{channel, title, text}] where text joins the
    title, text, big text and sub text extras (`android.title=String (…)`)."""
    out = []
    for block in dumpsys.split('NotificationRecord(')[1:]:
        if f'pkg={package}' not in block.split('\n', 1)[0] and f'pkg={package} ' not in block[:400]:
            continue
        channel = re.search(r'channel=(\S+)', block[:2000])
        fields = {}
        for key in ('title', 'text', 'bigText', 'subText'):
            m = re.search(rf'android\.{key}=\S+ \((.*)\)\s*$', block, re.M)
            if m:
                fields[key] = m.group(1)
        out.append({'channel': channel.group(1) if channel else '', 'title': fields.get('title', ''),
                    'text': ' · '.join(v for v in fields.values() if v)})
    return out


# ---------------------------------------------------------------------------
# The dry run's stand-in phone (no adb)
# ---------------------------------------------------------------------------

class DryPhone:
    """Shows what the app would after the same intents and taps, from the attendees' API (the dev static key and the
    CI device id). It proves the participant's flow and the run protocol, not the app's screens."""

    HEIGHT = 2400

    def __init__(self, package, api_factory):
        self.package, self.api_factory = package, api_factory
        self.device_id, self.api, self.event, self.bundle = '', None, None, None
        self.screen_name, self.detail, self.query, self.preview, self.mine = 'none', None, '', False, set()

    def install(self, apk):
        return {'install': 'dry run: nothing installed', 'version': 'dry'}

    def prepare(self):
        pass

    def fresh(self, device_id):
        self.device_id, self.api = device_id, self.api_factory(device_id)
        self.event = self.bundle = self.detail = None
        self.tab_details = {}
        self.screen_name, self.query, self.preview, self.mine = 'none', '', False, set()

    def resolve(self, url):
        return f'{self.package}/{ACTIVITY}' if join_code(url) else ''

    def _join_link(self, url):
        code = join_code(url)
        if not code:
            return False
        token = dict(p.split('=', 1) for p in (urlsplit(url).query or '').split('&') if '=' in p).get('preview')
        self.event = self.api.lookup(code)
        answer = self.api.join(self.event['id'], unquote(token) if token else None)
        self.preview = bool(answer.get('preview'))
        self.bundle = self.api.bundle(self.event['id'])
        self.screen_name = 'Home'
        return True

    def view(self, url, package=None):
        return self._join_link(url)

    def start_uri(self, uri):
        m = re.match(r'intent://([^#]+)#Intent;(.*);end$', uri)
        if not m or f'package={self.package};' not in m.group(2) + ';' or 'scheme=https' not in m.group(2):
            return False
        return self._join_link('https://' + m.group(1))

    def launch(self):
        if self.screen_name == 'none':
            self.screen_name = 'launch'

    def _tabs(self):
        display = (self.bundle or {}).get('display') or {}
        keys = display.get('tabs') or ['map', 'locations', 'schedule', 'notifications']
        return ['Home'] + [TAB_TITLES[k] for k in keys if k in TAB_TITLES]

    def _time(self, iso):
        zone = ZoneInfo(self.bundle['event'].get('timezone') or 'UTC')
        return datetime.fromisoformat(iso.replace('Z', '+00:00')).astimezone(zone).strftime('%-I:%M %p')

    def dump(self):
        nodes, y = [], 100

        def add(text='', desc='', action=None, selected=False):
            nonlocal y
            if y > self.HEIGHT * 0.8:  # below the fold, as a real list: not in the dump
                return
            nodes.append(Node(text=text, desc=desc, bounds=(0, y, 1080, y + 60), selected=selected, action=action))
            y += 70
        if self.screen_name in ('none', 'launch'):
            if self.screen_name == 'launch':
                add('Welcome to Attnd')
                add('', 'Event code', action=('field',))
                add('Join event', action=('join',))
            return Screen(nodes, self.HEIGHT)
        b, q = self.bundle, self.query.lower()
        add(b['event']['name'])
        if getattr(self, 'offline', False):
            add('Offline · last updated')
        for line in getattr(self, 'changes', lambda: [])():
            if self.screen_name == 'Schedule' and not self.detail:
                add(line)
        if self.preview:
            add('Instant updates on')
        if self.detail:
            kind, item = self.detail
            add(item['name'])
            for key in ('snippet', 'description'):
                if item.get(key):
                    add(item[key])
            if kind == 'item':
                if item.get('start_time'):
                    add(self._time(item['start_time']))
                added = item['id'] in self.mine
                add('', f'{item["name"]}, In my schedule' if added else f'Add {item["name"]} to my schedule',
                    action=('heart', item['id']))
            add('', 'Back', action=('back',))
        elif self.screen_name == 'Home':
            for n in b.get('notifications', [])[:3]:
                if n.get('priority') == 'urgent':
                    add(n['title'])
        elif self.screen_name == 'Map':
            add('', 'Google Map')
        elif self.screen_name == 'Places':
            add('', 'Search locations', action=('field',))
            for loc in b['locations']:
                if q in loc['name'].lower():
                    add(loc['name'], action=('place', loc))
        elif self.screen_name == 'Schedule':
            add('', 'Search schedule', action=('field',))
            if self.mine and not q:
                add('My schedule')
                for item in b['schedule']:
                    if item['id'] in self.mine:
                        add(item['name'], action=('item', item))
            for item in b['schedule']:
                if q in item['name'].lower():
                    add(item['name'], action=('item', item))
                    if item.get('start_time'):
                        add(self._time(item['start_time']))
        elif self.screen_name == 'Updates':
            for n in b.get('notifications', []):
                add(n['title'])
        for i, label in enumerate(self._tabs()):
            nodes.append(Node(text=label, bounds=(i * 150, self.HEIGHT - 150, i * 150 + 140, self.HEIGHT - 60),
                              selected=label == self.screen_name, action=('tab', label)))
        return Screen(nodes, self.HEIGHT)

    def tap(self, node):
        action = node.action or ()
        if not action:
            return
        if action[0] == 'tab':  # as the app: each tab keeps its own detail (a tab tapped again shows it again)
            self.tab_details = {**getattr(self, 'tab_details', {}), self.screen_name: self.detail}
            self.screen_name, self.query = action[1], ''
            self.detail = self.tab_details.get(action[1])
        elif action[0] in ('place', 'item'):
            self.detail = (action[0], action[1])
        elif action[0] == 'heart':
            self.mine ^= {action[1]}
            item = next((i for i in self.bundle['schedule'] if i['id'] == action[1]), {})
            self.prints = {**getattr(self, 'prints', {}), action[1]: (item.get('name'), item.get('start_time'))}
        elif action[0] == 'back':
            self.detail = None
        elif action[0] == 'join' and self.query:
            self._join_link(self.query) or self._join_code(self.query)
            self.query = ''

    def _join_code(self, code):
        self.event = self.api.lookup(code)
        self.api.join(self.event['id'])
        self.bundle, self.screen_name = self.api.bundle(self.event['id']), 'Home'
        return True

    def type_text(self, text):
        self.query = text

    def pull_to_refresh(self, screen):
        if self.event and not getattr(self, 'offline', False):
            self.bundle = self.api.bundle(self.event['id'])
            if self.detail:
                kind, item = self.detail
                rows = self.bundle['schedule' if kind == 'item' else 'locations']
                fresh = next((x for x in rows if x['id'] == item['id']), None)
                self.detail = (kind, fresh) if fresh else None

    def scroll(self, screen, up=False):
        pass

    def applied_version(self):
        return (self.bundle or {}).get('content_version')

    def to_top(self, screen):
        pass

    def back(self):
        self.detail = None

    def screenshot(self, path):
        return ''

    def logcat(self, path):
        pass

    def changes(self):
        """My schedule's organizer changes as the app words them (MyScheduleText): moved / cancelled."""
        lines, now = [], {i['id']: i for i in (self.bundle or {}).get('schedule', [])}
        for item_id, (name, start) in getattr(self, 'prints', {}).items():
            if item_id not in self.mine:
                continue
            item = now.get(item_id)
            if item is None:
                lines.append(f'{name} was cancelled.')
            elif item.get('start_time') != start and item.get('start_time'):
                lines.append(f'{item["name"]} moved to {self._time(item["start_time"])}.')
        return lines

    def notifications(self):
        return None  # no notification shade here: the checks that need one skip

    def network(self, on):
        self.offline = not on

    def relaunch(self):
        self.detail, self.query = None, ''
        if self.event:
            self.screen_name = 'Home'
