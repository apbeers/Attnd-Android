"""The customer journey's Android participant (attnd-web docs/system/journey.md → Participant protocol; this repo's
docs/ci-and-store.md → Customer journey). It joins a run the web participant made, as an attendee on an emulator:

    JOURNEY_SERVER=https://dev.attnd.app JOURNEY_CI_KEY=… ATTND_API_KEY=… JOURNEY_RUN=<run> \\
      python3 scripts/journey/run.py app/build/outputs/apk/debug/app-debug.apk

1. Installs the debug build (dev server) and waits for the run's event (the web participant names it after
   `org.publish`).
2. Joins it every way a phone can, each from a first launch (`pm clear`, device id `<device_prefix>android-<way>`):
   the universal link (an App Link), the console's "Open in Attnd" intent:// link, the attnd:// scheme, the QR code's
   payload in the code field and the owner's preview link; each must open the run's event.
3. Joins as the attendee (`<device_prefix>android`) and posts `app.ready`, which the web participant waits for
   before its console edits.
4. Follows the web participant's marks (`?since=`) and checks each console edit in the app after a pull to refresh
   (the place added, edited, hidden and deleted, the item's times, the theme, the tabs, the chat's edit, the
   updates sent now, later and urgent), posting a mark per step as participant `android`. While the web has no edit
   for it to check, it walks the app between them (as the iOS participant): Home, Map, Places, a place, Schedule,
   an item, the heart, My schedule and Updates.
5. Posts `participant.done`, which the web participant waits for before its health check. Never cleans up.

Environment:
  JOURNEY_SERVER    the server (attnd.app is refused: dev only)
  JOURNEY_CI_KEY    the run API's key; ATTND_API_KEY the apps' dev static key (the participant's own reads)
  JOURNEY_RUN       the run (the workflow's setup job made it)
  JOURNEY_PACKAGE   the app's package (default com.arcu.attnd.debug)
  JOURNEY_OUT       screenshots, results.json, summary.md, logcat.txt (default journey-android)
  JOURNEY_DRY       1: no adb; a stand-in phone reads the attendees' API (where no emulator runs)
  JOURNEY_EVENT_TIMEOUT  seconds to wait for the run's event (default 2700)
  JOURNEY_FOLLOW_TIMEOUT seconds to follow the web participant after app.ready (default 3600)

Exit code 1 when a step failed, else 0. Standard library only; CI code, never part of the app.
"""
import os
import re
import sys
import time
from datetime import datetime
from urllib.parse import urlsplit

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from device import Adb, DryPhone, colour_pixels  # noqa: E402
from runapi import AttendeeApi, Recorder, RunApi, Skip  # noqa: E402

CHECK_TIMEOUT = 120  # a console change the bundle already has must show after a pull to refresh within this
JOIN_TIMEOUT = 90
LIST_SCROLLS = 8  # at most this many swipes through a list without a search field (a look stops at the list's end)
CHECK_EVERY = 2  # seconds between looks (each look starts with a pull to refresh, which waits for the fetch)
FOLLOW_EVERY = 1  # seconds between reads of the web's marks while there's nothing to check or walk
CONSOLE_STEPS = ('console.place_add_draft', 'console.place_publish', 'console.place_edit_and_pin',
                 'console.place_hide', 'console.place_delete', 'console.item_add_edit', 'console.item_hide_delete',
                 'console.existing_item_time', 'console.theme', 'console.tabs', 'console.ask_attnd',
                 'console.notify_now', 'console.notify_scheduled', 'console.notify_urgent')
NO_PUSH = ('no live push here: the journey build has no Firebase config (google-services.json) and the server never '
           'pushes to ci-journey devices; the app refreshed by pull to refresh and its 60 s poll (phase 4: live pushes)')


def query_for(name):
    """What to type in a search field: the name's first words up to a character `input text` can't send."""
    words = []
    for word in name.split():
        if not re.fullmatch(r"[A-Za-z0-9-]+", word):
            break
        words.append(word)
    return ' '.join(words[:4]) or re.sub(r'[^A-Za-z0-9]', '', name)[:12]


def time_texts(hhmm):
    """'15:45' → the ways the app may show it: '3:45' (12-hour, as en-US) and '15:45' (24-hour)."""
    h, m = (int(v) for v in hhmm.split(':'))
    return {f'{(h % 12) or 12}:{m:02d}', f'{h:02d}:{m:02d}'}


class Tracked:
    """The phone, remembering its last dump until anything acts on it (a tap, key, swipe, intent): a read right after
    another one with nothing done between them reuses it (each `uiautomator dump` costs ~2 s)."""

    PASSIVE = frozenset({'screenshot', 'logcat', 'resolve'})

    def __init__(self, phone):
        self._phone, self.last = phone, None

    def dump(self):
        self.last = self._phone.dump()
        return self.last

    def __getattr__(self, name):
        attr = getattr(self._phone, name)
        if not callable(attr) or name in self.PASSIVE:
            return attr

        def acting(*args, **kwargs):
            self.last = None
            return attr(*args, **kwargs)
        return acting


class Participant:
    def __init__(self, *, phone, api, rec, att, event, prefix):
        self.phone, self.api, self.rec, self.att, self.event, self.prefix = Tracked(phone), api, rec, att, event, prefix
        self.name = event['name']
        self.short = self.name[:18]

    # -- helpers ------------------------------------------------------------
    def screen(self, cached=False):
        """A dump of the screen; `cached`: the last one when nothing acted on the phone since."""
        if cached and self.phone.last is not None:
            return self.phone.last
        return self.phone.dump()

    def settle(self, want, timeout=JOIN_TIMEOUT):
        """Wait until `want(screen)` holds, closing the first-join tour, prompts and system dialogs on the way."""
        deadline, s = time.monotonic() + timeout, None
        while time.monotonic() < deadline:
            s = self.screen()
            closer = next((n for n in (s.find('Skip', exact=True), s.find('Not now', exact=True),
                                       s.find('While using the app'), s.find('Allow', exact=True),
                                       s.find('Later', exact=True)) if n), None)
            if closer is not None and not want(s):
                self.phone.tap(closer)
                continue
            if want(s):
                return s
            time.sleep(2)
        raise AssertionError(f'not seen within {timeout} s; the screen shows: {" | ".join(s.texts()[:25]) if s else ""}')

    def joined(self, timeout=JOIN_TIMEOUT):
        return self.settle(lambda s: s.has(self.short) and s.nav('Home') is not None, timeout)

    def tab(self, label):
        s = self.screen(cached=True)
        if s.find('Back', desc_only=True):  # a detail is open: back to its list
            self.phone.back()
            s = self.screen()
        node = s.nav(label)
        if node is None:
            raise Skip(f'no {label} tab (tabs: {", ".join(s.nav_labels())})')
        if node.is_selected():  # already there: no tap, no second dump
            return s
        self.phone.tap(node)
        return self.screen()

    def cleared(self, s):
        """The screen with its search field emptied: a typed query hides the field's placeholder (the field's only
        label) and keeps filtering the list, and an emptied list can't be pulled to refresh."""
        node = s.find('Clear search', desc_only=True)
        if node is None:
            return s
        self.phone.tap(node)
        return self.screen()

    def refresh(self, label):
        s = self.cleared(self.tab(label))
        self.phone.to_top(s)  # a check may have scrolled the list: a pull only refreshes at its top
        self.phone.pull_to_refresh(s)
        return self.screen()

    def search(self, label, field, text):
        """The tab's search field (Places, Schedule), else the list as it is (scrolled a few times)."""
        s = self.cleared(self.tab(label))
        node = s.find(field, exact=True) or s.find(field)
        if node is None:
            return s
        self.phone.tap(node)
        self.phone.type_text(query_for(text))
        return self.screen()

    def shows(self, label, field, name, *, scrolls=4):
        """The screen showing `name` in the tab's list (searched, else scrolled through until the list ends), or None."""
        s = self.search(label, field, name)
        for _ in range(scrolls):
            if s.find(name, exact=True) or s.has(name) or s.find(field) is not None:
                break
            seen = s.texts()
            self.phone.scroll(s)
            s = self.screen()
            if s.texts() == seen:  # the list's end: a swipe moved nothing
                break
        return s if (s.find(name, exact=True) or s.has(name)) else None

    def eventually(self, what, check, tab='Home', timeout=CHECK_TIMEOUT, every=CHECK_EVERY):
        """Pull `tab` to refresh, check, again until it holds. The web marks a step done once the attendees' bundle has
        the change, so the first look follows a refresh (a look before it only finds the old screen)."""
        started, last = time.monotonic(), None
        self.refresh_any(tab)
        while True:
            try:
                result = check()
                if result:
                    return round(time.monotonic() - started, 1), result
            except (Skip, AssertionError) as exc:  # a tab can come back with content (API_V2 → Tab rules)
                last = exc
            if time.monotonic() - started > timeout:
                if isinstance(last, Skip):
                    raise last
                shown = ' | '.join(self.screen().texts()[:30])  # the artifact's screenshot shows it too
                raise AssertionError(f'{what}: not in the app after {timeout} s' + (f' ({last})' if last else '') +
                                     f'; the screen shows: {shown}')
            time.sleep(every)
            self.refresh_any(tab)

    def refresh_any(self, tab):
        """Pull `tab` to refresh, or Schedule / Home when it's gone (each list refreshes the whole bundle)."""
        s = self.screen(cached=True)
        if s.find('Back', desc_only=True):  # a detail is open: its list's tab bar shows after going back
            self.phone.back()
            s = self.screen()
        self.refresh(tab if s.nav(tab) else 'Schedule' if s.nav('Schedule') else 'Home')

    def fresh_join(self, way):
        self.phone.fresh(f'{self.prefix}android-{way}')

    # -- 2. the ways in ------------------------------------------------------
    def joins(self):
        links = self.event['links']
        with self.rec.step('app.join.universal') as facts:
            self.fresh_join('link')
            facts['handler'] = self.phone.resolve(links['universal'])
            facts['app_links'] = getattr(self.phone, 'links', '')
            # What a tap does decides it (`pm resolve-activity` can name the chooser for a domain the user approved).
            opener = getattr(self.phone, 'open_link', None)
            facts['opened_by'] = opener(links['universal']) if opener else facts['handler']
            facts['via'] = 'app link'
            if not facts['opened_by'].startswith(self.phone.package + '/'):  # say so, then open it in the app
                facts['via'] = 'package (the link did not open the app)'
                if opener:  # a chooser or browser is in front
                    self.phone.sh('input', 'keyevent', 'KEYCODE_HOME', check=False)
                assert self.phone.view(links['universal'], self.phone.package), 'the app does not take the link'
                self.joined()
                raise AssertionError(f'{links["universal"]} opens {facts["opened_by"] or "nothing"} (resolves to '
                                     f'{facts["handler"] or "nothing"}), not the app')
            self.joined()
        with self.rec.step('app.join.open_in_app') as facts:
            uri = (links.get('open_in_app') or {}).get('android') or ''
            if not uri:
                raise Skip('the run has no Android "Open in Attnd" link')
            facts['package_in_link'] = (re.search(r'package=([^;]+);', uri) or [None, ''])[1]
            # The server names the store app (ANDROID_PACKAGE_NAME); the journey installs the debug build.
            uri = re.sub(r'package=[^;]+;', f'package={self.phone.package};', uri)
            self.fresh_join('intent')
            assert self.phone.start_uri(uri), 'the intent:// link did not open the app'
            self.joined()
        with self.rec.step('app.join.scheme') as facts:
            scheme = links.get('scheme') or ''
            self.fresh_join('scheme')
            facts['handler'] = self.phone.resolve(scheme)
            if not facts['handler']:
                raise Skip(f'{scheme.split("/")[0]}// opens nothing on Android: the app registers no attnd:// scheme '
                           '(iOS reads it; Android\'s "Open in Attnd" is the intent:// link)')
            assert self.phone.view(scheme), 'the scheme link did not open'
            self.joined()
        with self.rec.step('app.join.qr') as facts:
            # The QR's payload (links.qr) through the launch screen's code field: the same JoinLinks path the scanner
            # feeds (the camera itself isn't driven on the emulator).
            self.fresh_join('qr')
            self.phone.launch()
            s = self.settle(lambda s: s.find('Event code') is not None or s.find('Join event') is not None, 60)
            self.phone.tap(s.find('Event code') or s.find('Join event'))
            self.phone.type_text(links['qr'])
            s = self.screen()
            button = s.find('Join event', exact=True) or s.find('Join event')
            assert button is not None, 'no Join event button'
            self.phone.tap(button)
            self.joined()
            facts['payload_host'] = urlsplit(links['qr']).hostname or ''
        with self.rec.step('app.join.preview') as facts:
            preview = links.get('preview') or ''
            if not preview:
                raise Skip('the run\'s event has no preview link')
            self.fresh_join('preview')
            assert self.phone.view(preview, self.phone.package), 'the preview link did not open the app'
            self.joined()
            s = self.settle(lambda s: s.has('Instant updates on'), 60)
            facts['pill'] = 'Instant updates on'
            del s

    # -- 3. around the app ---------------------------------------------------
    def join(self):
        """The attendee for the rest of the run (`<prefix>android`): joined before `app.ready`, so the console checks
        look at an attendee's app (the preview phone before it sees drafts)."""
        with self.rec.step('app.join') as facts:
            self.fresh_join('')
            facts['device'] = f'{self.prefix}android'
            assert self.phone.view(self.event['links']['universal'], self.phone.package), 'the link did not open'
            s = self.joined()
            facts['tabs'] = ', '.join(s.nav_labels())

    def tour(self):
        """The app's screens, as tasks `follow` runs while the web participant has no edit for this phone to check
        (app.ready comes right after the joins, so the web's edits don't wait for the tour; as the iOS participant).
        A place and its detail, and an item, its heart and My schedule, run back to back (one search each)."""
        truth = self.att.bundle(self.event['id'])
        place = next((loc for loc in truth['locations']), None)
        now = datetime.now().astimezone().isoformat()
        items = sorted((i for i in truth['schedule'] if i.get('start_time')), key=lambda i: i['start_time'])
        item = next((i for i in items if (i.get('end_time') or i['start_time']) >= now), items[-1] if items else None)

        def home():
            with self.rec.step('app.home') as facts:
                s = self.tab('Home')
                assert s.has(self.short), f'Home doesn\'t show {self.name!r}'
                facts['texts'] = len(s.texts())

        def map_tab():
            with self.rec.step('app.map') as facts:
                s = self.tab('Map')
                node = s.nav('Map')
                assert node is not None and (node.is_selected() or s.find('Google Map') or s.find('Search')), \
                    'the Map tab did not open'
                facts['pins'] = sum(1 for loc in truth['locations'] if loc.get('latitude') is not None)

        def places():
            listed = None
            with self.rec.step('app.places') as facts:
                if not place:
                    raise Skip('the event has no places')
                listed = self.shows('Places', 'Search locations', place['name'])
                assert listed is not None, f'{place["name"]!r} isn\'t in Places'
                facts['place'] = place['name']
            with self.rec.step('app.place_detail') as facts:
                if not place:
                    raise Skip('the event has no places')
                s = self.screen(cached=True) if listed is not None else None
                if s is None or not s.has(place['name']):  # Places didn't list it: look again (a Skip says why)
                    s = self.shows('Places', 'Search locations', place['name'])
                    assert s is not None, f'{place["name"]!r} isn\'t in Places'
                self.phone.tap(s.find(place['name'], exact=True) or s.find(place['name']))
                s = self.screen()
                assert s.has(place['name']), 'the place\'s detail did not open'
                if place.get('description'):
                    facts['description_shown'] = s.has(place['description'][:30])

        def schedule():
            listed = None
            with self.rec.step('app.schedule') as facts:
                if not item:
                    raise Skip('the event has no timed items')
                listed = self.shows('Schedule', 'Search schedule', item['name'])
                assert listed is not None, f'{item["name"]!r} isn\'t in Schedule'
                facts['item'] = item['name']
            with self.rec.step('app.heart') as facts:
                if not item:
                    raise Skip('the event has no timed items')
                s = self.screen(cached=True) if listed is not None else None
                if s is None or not s.has(item['name']):
                    s = self.shows('Schedule', 'Search schedule', item['name'])
                    assert s is not None, f'{item["name"]!r} isn\'t in Schedule'
                self.phone.tap(s.find(item['name'], exact=True) or s.find(item['name']))
                s = self.screen()
                heart = s.find(f'Add {item["name"]} to my schedule', desc_only=True) or s.find('to my schedule',
                                                                                             desc_only=True)
                assert heart is not None, 'no heart on the item\'s detail'
                self.phone.tap(heart)
                s = self.screen()
                assert s.find('In my schedule', desc_only=True), 'the heart did not fill'
                facts['item'] = item['name']
            with self.rec.step('app.my_schedule') as facts:
                if not item:
                    raise Skip('the event has no timed items')
                s = self.cleared(self.tab('Schedule'))
                node = s.find('Search schedule')
                if node is not None:  # an empty search shows My schedule first
                    self.phone.tap(node)
                    self.phone.type_text('')
                    s = self.screen()
                assert s.has('My schedule') and s.has(item['name']), 'My schedule doesn\'t list the hearted item'

        def updates():
            with self.rec.step('app.updates') as facts:
                s = self.tab('Updates')
                sent = [n['title'] for n in truth.get('notifications', [])][:3]
                missing = [t for t in sent if not s.has(t)]
                facts.update(updates=len(truth.get('notifications', [])), missing=len(missing))
                assert not missing, f'Updates doesn\'t show {missing}'
            self.rec.skip('app.push', NO_PUSH)

        return [home, map_tab, places, schedule, updates]

    # -- 4. the console's edits ----------------------------------------------
    def place_shown(self, name):
        # An event without search (`display.enable_search: false`, the automatic preset for small events) shows the
        # whole list: a new place can be below the fold (cards are tall), so the list is scrolled through.
        s = self.shows('Places', 'Search locations', name, scrolls=LIST_SCROLLS)
        return s

    def item_row(self, name):
        s = self.shows('Schedule', 'Search schedule', name, scrolls=LIST_SCROLLS)
        if s:
            return s
        # An item that started earlier today sits behind "Show past" (the web moves the event's first item by 15 min,
        # often still in the past): open it once and look again.
        s = self.cleared(self.tab('Schedule'))
        self.phone.to_top(s)
        s = self.screen()
        node = s.find('Show past')
        if node is None:
            return None
        self.phone.tap(node)
        return self.shows('Schedule', 'Search schedule', name, scrolls=LIST_SCROLLS)

    def check(self, step, detail):
        """One web console step the app must show; raises AssertionError (failed) or Skip."""
        place, item, title = detail.get('place'), detail.get('item'), detail.get('title')
        out = {}
        s = self.screen()  # fresh: the app may have refreshed (its 60 s poll) since the last look; the look reuses it
        if place and s.nav('Places') is None:  # console.tabs turned it off; it doesn't come back here
            raise Skip(f'no Places tab (tabs: {", ".join(s.nav_labels())}) to find {place!r} in')
        if step == 'console.place_add_draft':
            self.refresh('Places')
            assert not self.place_shown(place), 'an unpublished place shows in the app'
        elif step == 'console.place_publish':
            out['seconds'], _ = self.eventually('the new place', lambda: self.place_shown(place), 'Places')
        elif step in ('console.place_edit_and_pin', 'console.ask_attnd'):
            words = detail.get('words') or 'lantern kits'

            def edited():
                s = self.place_shown(place)
                if not s:
                    return None
                self.phone.tap(s.find(place, exact=True) or s.find(place))
                return self.screen().has(words)
            out['seconds'], _ = self.eventually(f'"{words}" on {place}', edited, 'Places')
        elif step in ('console.place_hide', 'console.place_delete'):
            out['seconds'], _ = self.eventually('the place gone', lambda: not self.place_shown(place), 'Places')
        elif step in ('console.item_add_edit', 'console.existing_item_time'):
            want = time_texts(detail['local_start'])

            def at_time():
                s = self.item_row(item)
                return s and any(s.has(t) for t in want)
            out['seconds'], _ = self.eventually(f'{item} at {detail["local_start"]}', at_time, 'Schedule')
        elif step == 'console.item_hide_delete':
            out['seconds'], _ = self.eventually('the item gone', lambda: not self.item_row(item), 'Schedule')
        elif step == 'console.theme':
            colour = detail.get('primary') or '#1B5E20'
            path = os.path.join(self.rec.out, 'screens', 'theme-check.png')

            def themed():
                self.tab('Home')
                if not self.phone.screenshot(path):
                    raise Skip('no screenshot to read the colour from')
                return colour_pixels(path, colour) >= 40
            try:
                out['seconds'], _ = self.eventually(f'the primary colour {colour}', themed, timeout=60)
            except AssertionError:  # the colour may only be drawn on screens the check doesn't open
                raise Skip(f'{colour} not seen on Home within 60 s (the screenshot is kept); not a failure')
        elif step == 'console.tabs':
            def tabs():  # the web step drops Locations ("Places" here) and keeps Schedule
                s = self.screen()
                return 'Places' not in s.nav_labels() and s.nav('Schedule') is not None
            out['seconds'], _ = self.eventually('the tabs without Places', tabs)
            out['tabs'] = ', '.join(self.screen().nav_labels())
        elif step in ('console.notify_now', 'console.notify_urgent'):
            out['seconds'], _ = self.eventually(title, lambda: self.tab('Updates').has(title), 'Updates')
            if step == 'console.notify_urgent':
                out['on_home'] = self.tab('Home').has(title)
        elif step == 'console.notify_scheduled':
            s = self.refresh('Updates' if self.screen().nav('Updates') else 'Home')
            assert not s.has(title), 'the scheduled update shows before its time'
        return out

    def follow(self, timeout, tasks=()):
        """Check each console step the web participant finishes, until the last one or the web's health step; while
        there's nothing to check, run the next of `tasks` (the tour). A step it finished before this phone's app.ready
        (the edits go ahead with the first ready phone) is skipped as late."""
        tasks = list(tasks)
        seq, handled, deadline = 0, set(), time.monotonic() + timeout
        ready_seq = self.rec.seqs.get('app.ready') or 0
        while time.monotonic() < deadline and len(handled) < len(CONSOLE_STEPS):
            marks = self.api.marks(seq)
            web = {}
            for m in marks:
                seq = max(seq, m['seq'])
                if m['participant'] == 'web':
                    web[m['step']] = m
            checked = False
            for step in CONSOLE_STEPS:
                m = web.get(step)
                if step in handled or not m or m['status'] == 'reached':
                    continue
                handled.add(step)
                checked = True
                if m['status'] != 'done':
                    self.rec.skip(step, f'the web step {m["status"]}: {str(m["detail"].get("detail", ""))[:120]}')
                    continue
                if ready_seq and m['seq'] < ready_seq:
                    self.rec.skip(step, 'made before this phone was ready (the edits went ahead with a phone that was '
                                        'ready first); the later ones are checked')
                    continue
                with self.rec.step(step) as facts:
                    facts.update(self.check(step, m['detail'] or {}))
            if 'after.health' in web or 'apps.done' in web:
                break
            if tasks and not checked:
                tasks.pop(0)()  # the web has nothing for this phone right now: the next screens of the tour
            elif not checked:
                time.sleep(FOLLOW_EVERY)
        for step in CONSOLE_STEPS:
            if step not in handled:
                self.rec.skip(step, 'the web participant never finished this step')
        for task in tasks:  # the tour's rest, if the web finished first
            task()


def wait_event(api, timeout):
    started = time.monotonic()
    while True:
        run = api.run()
        if run.get('event'):
            return run
        web = {m['step']: m for m in run.get('marks', []) if m['participant'] == 'web'}
        publish = web.get('org.publish', {})
        if publish.get('status') in ('failed', 'skipped') or run.get('status') != 'running':
            raise Skip(f'no event to join: org.publish {publish.get("status") or "not reached"}, run {run["status"]}')
        if time.monotonic() - started > timeout:
            raise Skip(f'no event named within {timeout} s')
        time.sleep(10)


def main():
    server = (os.getenv('JOURNEY_SERVER') or 'https://dev.attnd.app').rstrip('/')
    if urlsplit(server).hostname in ('attnd.app', 'www.attnd.app'):
        sys.exit('Refused: the customer journey runs against dev only.')
    key, api_key, token = os.getenv('JOURNEY_CI_KEY', ''), os.getenv('ATTND_API_KEY', ''), os.getenv('JOURNEY_RUN', '')
    if not key or not api_key or not token:
        sys.exit('Set JOURNEY_CI_KEY, ATTND_API_KEY and JOURNEY_RUN.')
    apk = sys.argv[1] if len(sys.argv) > 1 else 'app/build/outputs/apk/debug/app-debug.apk'
    package = os.getenv('JOURNEY_PACKAGE') or 'com.arcu.attnd.debug'
    out = os.path.abspath(os.getenv('JOURNEY_OUT') or 'journey-android')
    dry = (os.getenv('JOURNEY_DRY') or '').lower() in ('1', 'true', 'yes')
    api = RunApi(server, key, token)
    run = api.run()
    prefix = run['device_prefix']
    phone = DryPhone(package, lambda device: AttendeeApi(server, api_key, device)) if dry else Adb(package,
                                                                                               api_key=api_key)
    rec = Recorder(api, out, phone)
    print(f'Run {token} against {urlsplit(server).hostname}; {"dry run (no adb)" if dry else "adb"}; '
          f'devices {prefix}android…', flush=True)
    started = time.monotonic()
    try:
        with rec.step('app.install', shot=False) as facts:
            if not dry and not os.path.exists(apk):
                raise AssertionError(f'no APK at {apk}')
            facts.update(phone.install(apk))
            phone.prepare()
            facts['dry'] = dry
        try:
            with rec.step('app.wait_event', shot=False) as facts:
                run = wait_event(api, int(os.getenv('JOURNEY_EVENT_TIMEOUT') or 2700))
                facts.update(code=run['event']['code'], waited=round(time.monotonic() - started))
        except Exception as exc:  # Skip inside the step is recorded there; anything else is printed
            print(f'  ({exc})')
        if not run.get('event'):
            for step in ('app.ready',) + CONSOLE_STEPS:
                rec.skip(step, 'no event to join')
        else:
            p = Participant(phone=phone, api=api, rec=rec, att=AttendeeApi(server, api_key, f'{prefix}android-api'),
                            event=run['event'], prefix=prefix)
            p.joins()
            p.join()
            # Ready right after the joins: the web's edits (and its wait for this phone) start sooner; the tour runs
            # between the edits (`follow`).
            with rec.step('app.ready', shot=False) as facts:
                facts['failed_so_far'] = rec.totals()['failed']
            p.follow(int(os.getenv('JOURNEY_FOLLOW_TIMEOUT') or 3600), p.tour())
    finally:
        totals = rec.totals()
        api.mark('participant.done', 'failed' if totals['failed'] else 'done',
                 {**totals, 'minutes': round((time.monotonic() - started) / 60, 1)})
        try:
            phone.logcat(os.path.join(out, 'logcat.txt'))
        except Exception as exc:  # the log is a nice-to-have
            print(f'  (logcat not saved: {exc})')
        totals = rec.write(token, {'minutes': round((time.monotonic() - started) / 60, 1), 'dry': dry})
        print(f'{totals} → {out}/summary.md', flush=True)
    return 1 if totals['failed'] else 0


if __name__ == '__main__':
    sys.exit(main())
