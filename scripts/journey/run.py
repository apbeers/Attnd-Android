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
# At most this many swipes through a list without a search field (a look stops at the list's end). Place cards are
# about a swipe tall and an emulator swipe moves the list by less than its length (no fling), so 8 swipes stopped
# short of the last card of a 7-place event, where a new place is: journeys #43 and #44 (Dec 13, 2026) never saw it
# although the app had applied the published bundle within seconds.
LIST_SCROLLS = 24
CHECK_EVERY = 2  # seconds between looks (each look starts with a pull to refresh, which waits for the fetch)
FOLLOW_EVERY = 1  # seconds between reads of the web's marks while there's nothing to check or walk
CONSOLE_STEPS = ('console.place_add_draft', 'console.place_publish', 'console.place_edit_and_pin',
                 'console.place_hide', 'console.place_delete', 'console.item_add_edit', 'console.item_hide_delete',
                 'console.existing_item_time', 'console.theme', 'console.tabs', 'console.ask_attnd',
                 'console.notify_now', 'console.notify_scheduled', 'console.notify_urgent')
# During the event (phase 4): live changes, a real urgent push, offline. `live.offline` has two halves: when the web
# reaches it this phone goes offline and posts `app.offline` (the cached event opens); when it's done, back online.
LIVE_STEPS = ('live.setup', 'live.item_move', 'live.item_cancel', 'live.urgent', 'live.offline')
# JOURNEY_FCM=1: the build has the Firebase config (journey.yml writes google-services.json when it has it), so the app
# registers a real FCM token and dev pushes to this run's devices (attnd-web events/push.py `journey_pushes`).
FCM = (os.getenv('JOURNEY_FCM') or '').lower() in ('1', 'true', 'yes')
PUSH_WINDOW = 45  # a content_updated push refreshes the app within its jitter (≤ 1 s on a small event) plus the fetch
NO_PUSH = ('no real push here: this build has no Firebase config (journey.yml writes google-services.json only with '
           'the GOOGLE_SERVICES_JSON_B64 secret / dev config var); the app refreshed by pull to refresh and its poll')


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
        self.via_push = []  # the live steps whose change arrived by push (no pull)
        self._my_schedule = None  # the Schedule tab's My schedule section (my_schedule_shown)
        self.live_follows = False  # the Live Update showed Now / Next at live.setup (not an urgent announcement)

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
        """`label`'s tab at its root list. Each tab keeps its own list / detail state, so tapping a tab can bring back
        a detail an earlier step left open on it (e.g. app.place_detail's place): every detail is closed before and
        after the tap, so a look always starts from the list (a pull to refresh on a detail does nothing)."""
        s = self.to_root(self.screen(cached=True))
        for _ in range(2):  # closing a detail can land on another tab: tap ours again
            node = s.nav(label)
            if node is None:
                raise Skip(f'no {label} tab (tabs: {", ".join(s.nav_labels())})')
            if node.is_selected():  # already there: no tap, no second dump
                return s
            self.phone.tap(node)
            s = self.to_root(self.screen())
        return s

    def to_root(self, s, tries=3):
        """The screen with every open detail closed: its own back arrow ("Back", the pane's navigateBack) is tapped
        until none shows, then the system Back key as a last resort."""
        for _ in range(tries):
            back = s.find('Back', exact=True, desc_only=True)
            if back is None:
                return s
            self.phone.tap(back)
            s = self.screen()
        if s.find('Back', exact=True, desc_only=True):
            self.phone.back()
            s = self.screen()
        return s

    def close_detail(self):
        """[to_root] between a tour step and the next: a failure here is the next look's to report (tab() closes it)."""
        try:
            self.to_root(self.screen())
        except Exception as exc:  # e.g. a failed dump: the next step's tab() tries again
            print(f'  (detail not closed: {exc})', flush=True)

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
        if node is None:  # swiped through from its top: an earlier look (or check) may have left it scrolled down
            self.phone.to_top(s)
            return self.screen()
        query = query_for(text)
        for _ in range(2):  # a tap while the app is busy (a bundle just applied) can miss the field: type it again
            self.phone.tap(node)
            self.phone.type_text(query)
            s = self.screen()
            typed = next((n for n in s.nodes if n.editable), None)
            if typed is None or query.lower() in (typed.text or '').lower():
                break
            node = s.find(field, exact=True) or s.find(field) or typed
        return s

    def shows(self, label, field, name, *, scrolls=LIST_SCROLLS):
        """The screen showing `name` in the tab's list (searched, else scrolled through until the list ends), or None."""
        s = self.search(label, field, name)
        swipes, still = 0, 0
        for _ in range(scrolls):
            if s.find(name, exact=True, rows=True) or s.has_row(name) or s.find(field) is not None:
                break
            seen = s.texts()
            self.phone.scroll(s)
            swipes += 1
            s = self.screen()
            if s.find('Back', exact=True, desc_only=True) is not None:
                # The swipe landed as a tap on a row and opened its detail (journey #61: Schedule stopped on "Food
                # truck tasting hour", and the swipes after it moved nothing on the detail, read as the list's end).
                s = self.to_root(s)
                still = 0
                continue
            if s.texts() == seen:  # the list's end: a swipe moved nothing (twice: a dropped swipe isn't the end)
                still += 1
                if still >= 2:
                    break
            else:
                still = 0
        found = bool(s.find(name, exact=True, rows=True) or s.has_row(name))
        self.last_look = f'{label}: {"found" if found else "not found"} after {swipes} swipes' + (
            ', at the list\'s end' if still >= 2 else '')
        return s if found else None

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
            # Each look says what it saw and which bundle the app has applied (its logcat), so a slow step tells a
            # late bundle from a look that missed what the app shows.
            print(f'  look at {round(time.monotonic() - started)} s: {getattr(self, "last_look", "-")}; '
                  f'app bundle {self.phone.applied_version()}', flush=True)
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
        s = self.to_root(self.screen(cached=True))  # a detail open: its list's tab bar shows once it's closed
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
                self.phone.tap(s.find(place['name'], exact=True, rows=True) or s.find(place['name'], rows=True))
                s = self.screen()
                # The detail, not the list behind a search field that still holds the name.
                assert s.has_row(place['name']) and not any(n.editable for n in s.nodes), \
                    'the place\'s detail did not open'
                if place.get('description'):
                    facts['description_shown'] = s.has(place['description'][:30])
            self.close_detail()  # after its screenshot: the Places tab opens on its list for the console's checks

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
                self.phone.tap(s.find(item['name'], exact=True, rows=True) or s.find(item['name'], rows=True))
                s = self.screen()
                heart = s.find(f'Add {item["name"]} to my schedule', desc_only=True) or s.find('to my schedule',
                                                                                             desc_only=True)
                assert heart is not None, 'no heart on the item\'s detail'
                self.phone.tap(heart)
                s = self.screen()
                assert s.find('In my schedule', desc_only=True), 'the heart did not fill'
                facts['item'] = item['name']
            self.close_detail()  # the item's, after its screenshot: Schedule opens on its list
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
            with self.rec.step('app.push', shot=False) as facts:
                if not FCM:
                    raise Skip(NO_PUSH)
                # The app sends its FCM token with join / devices/: the server must have one for this device.
                mine = self.device_row('android')
                facts['server'] = str(mine)
                assert mine and mine.get('push_token'), f'dev has no push token for {self.prefix}android: {mine}'

        return [home, map_tab, places, schedule, updates]

    # -- 4. the console's edits ----------------------------------------------
    def place_shown(self, name):
        # An event without search (`display.enable_search: false`, the automatic preset for small events) shows the
        # whole list: a new place can be below the fold (cards are tall), so the list is scrolled through.
        s = self.shows('Places', 'Search locations', name, scrolls=LIST_SCROLLS)
        return s

    def top_row(self, name):
        """[item_row] from the list's top: without a search field the list is swiped down from where it is."""
        s = self.cleared(self.tab('Schedule'))
        self.phone.to_top(s)
        return self.item_row(name)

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
                self.phone.tap(s.find(place, exact=True, rows=True) or s.find(place, rows=True))
                s = self.screen()
                shown = s.has(words)
                self.to_root(s)  # closed: the next look (and step) starts from the Places list
                return shown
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

    # -- 5. during the event (phase 4) -----------------------------------------
    def device_row(self, suffix):
        """This run's device as dev has it (run API inspect → devices: token present or not, never the token)."""
        try:
            rows = self.api.call('GET', 'inspect/').get('devices', [])
        except Exception as exc:  # informational: the caller asserts on the row
            return {'error': str(exc)[:120]}
        return next((d for d in rows if d['device'] == suffix), None)

    def live_text(self):
        """The Live Update's text (channel `live_update`), '' when none is up, None without a notification shade."""
        shown = self.phone.notifications()
        if shown is None:
            return None
        return ' | '.join(n['text'] for n in shown if n['channel'] == 'live_update')

    def tray(self, title):
        """A pushed notification (not the Live Update) with this title, or None; None too without a shade."""
        shown = self.phone.notifications() or []
        return next((n for n in shown if n['channel'] != 'live_update' and title in n['text']), None)

    def schedule_has(self, text):
        """The Schedule tab (My schedule's organizer changes sit at its top) showing `text`, scrolled to its end."""
        s = self.cleared(self.tab('Schedule'))
        self.phone.to_top(s)  # My schedule (its changes first) heads the list: a check may have scrolled it
        s = self.screen()
        for _ in range(4):
            if s.has(text):
                return s
            seen = s.texts()
            self.phone.scroll(s)
            s = self.screen()
            if s.texts() == seen:
                break
        return None

    def my_schedule_shown(self):
        """Whether the Schedule tab has its My schedule section (API-027 layout `my_schedule`; its header heads the list
        while anything is in it), where My schedule's organizer changes show."""
        if self._my_schedule is None:
            s = self.cleared(self.tab('Schedule'))
            self.phone.to_top(s)  # the section's header ("My Schedule", not a heart's "… my schedule") heads the list
            self._my_schedule = self.screen().find('My Schedule', exact=True) is not None
        return self._my_schedule

    def heart(self, name):
        s = self.item_row(name)
        assert s is not None, f'{name!r} isn\'t in Schedule'
        self.phone.tap(s.find(name, exact=True, rows=True) or s.find(name, rows=True))
        s = self.screen()
        if not s.find('In my schedule', desc_only=True):
            heart = s.find(f'Add {name} to my schedule', desc_only=True) or s.find('to my schedule', desc_only=True)
            assert heart is not None, f'no heart on {name!r}'
            self.phone.tap(heart)
            assert self.screen().find('In my schedule', desc_only=True), f'the heart on {name!r} did not fill'
        self.to_root(self.screen())

    def pushed(self, check):
        """With FCM: seconds until `check()` holds without touching the app (a content_updated push refreshed it; the
        5-minute safety poll can't in this window), else None."""
        if not FCM:
            return None
        started = time.monotonic()
        while time.monotonic() - started < PUSH_WINDOW:
            try:
                if check():
                    return round(time.monotonic() - started, 1)
            except (Skip, AssertionError):  # not there yet
                pass
            time.sleep(2)
        return None

    def live_check(self, step, detail):
        """One `live.*` step: the push's effect on the Live Update first (no touch), then the app's screens."""
        out, live = {}, self.live_text
        if step == 'live.setup':
            now_item, soon_item = detail['now_item'], detail['soon_item']
            out['seconds'], _ = self.eventually('both live items', lambda: self.item_row(soon_item), 'Schedule')
            self.heart(now_item)
            self.heart(soon_item)
            if live() is not None:  # the Live Update follows My schedule: now its item is Now
                out['live_seconds'], text = self.eventually('the Live Update', live, 'Schedule', timeout=60)
                out['live_update'] = text[:150]
                # While an urgent announcement is up (the console's, until it expires) the Live Update shows it
                # instead of Now / Next: then its following is reported, not checked.
                self.live_follows = now_item in text
                out['live_follows'] = self.live_follows
        elif step == 'live.item_move':
            item, want = detail['item'], time_texts(detail['local_start'])
            moved = lambda: (lambda t: item in t and any(w in t for w in want))(live() or '')  # noqa: E731
            if (seconds := self.pushed(moved)) is not None:
                out.update(via='push', push_seconds=seconds)
            if self.my_schedule_shown():
                out['seconds'], _ = self.eventually(f'"{item} moved to"', lambda: self.schedule_has(f'{item} moved to'),
                                                    'Schedule')
            else:  # the event's Schedule layout has no My schedule section (API-027): the item's row at its new time
                out['organizer_change'] = 'not shown: no My schedule section in this event\'s Schedule tab'
                out['seconds'], _ = self.eventually(f'{item} at {"/".join(sorted(want))}', lambda: (
                    lambda r: r is not None and any(r.has(w) for w in want))(self.top_row(item)), 'Schedule')
            if live() is not None and self.live_follows:
                self.eventually('the Live Update at the new time', moved, 'Schedule', timeout=60)
            if live() is not None:
                out['live_update'] = (live() or '')[:150]
        elif step == 'live.item_cancel':
            item = detail['item']
            gone = lambda: (lambda t: bool(t) and item not in t)(live() or '')  # noqa: E731
            if (seconds := self.pushed(gone)) is not None:
                out.update(via='push', push_seconds=seconds)
            if self.my_schedule_shown():
                out['seconds'], _ = self.eventually(f'"{item} was cancelled."',
                                                    lambda: self.schedule_has(f'{item} was cancelled'), 'Schedule')
            else:  # no My schedule section (above): the item gone from Schedule
                out['organizer_change'] = 'not shown: no My schedule section in this event\'s Schedule tab'
                # As a row of its own: the planner's "Replace <item> with this?" snackbar (an overlap with another
                # hearted item) can still name it.
                out['seconds'], _ = self.eventually(f'{item} gone', lambda: (
                    lambda r: r is None or r.find(item, exact=True) is None)(self.top_row(item)), 'Schedule')
            if live() is not None and self.live_follows:
                self.eventually('the Live Update without the cancelled item', gone, 'Schedule', timeout=60)
            if live() is not None:
                out['live_update'] = (live() or '')[:150]
        elif step == 'live.urgent':
            title = detail['title']
            if FCM:  # the urgent FCM data message → a notification on the urgent channel (and the Live Update's block)
                started, got = time.monotonic(), None
                while time.monotonic() - started < 60 and not got:
                    got = self.tray(title)
                    time.sleep(2)
                out['push_notification'] = f'{got["channel"]} after {round(time.monotonic() - started)} s' if got else 'none'
                assert got, f'no urgent push notification "{title}" within 60 s (FCM token on dev: ' \
                            f'{self.device_row("android")})'
                out['via'] = 'push'
            out['seconds'], _ = self.eventually(f'the urgent banner "{title}"', lambda: self.tab('Home').has(title))
            if live() is not None:
                self.eventually('the urgent block on the Live Update', lambda: title in (live() or ''), timeout=60)
                out['live_update'] = (live() or '')[:150]
        return out

    def go_offline(self):
        """Network off, the app reopened from cold: the event must open from what it stored, with the offline notice."""
        with self.rec.step('app.offline') as facts:
            before = self.att.bundle(self.event['id'])
            self.phone.network(False)
            self.phone.relaunch()
            s = self.joined()
            facts['opens_offline'] = True
            facts['notice'] = s.has('Offline')
            # An item still to come (one that ended sits behind "Show past", which an earlier check may have toggled).
            now = datetime.now().astimezone().isoformat()
            timed = sorted((i for i in before.get('schedule', []) if i.get('start_time')), key=lambda i: i['start_time'])
            sample = next((i['name'] for i in timed if (i.get('end_time') or i['start_time']) >= now), None)
            if sample:
                facts['cached_item'] = bool(self.item_row(sample))
                assert facts['cached_item'], f'{sample!r} isn\'t in the stored schedule offline'
            # The notice shows after 3 failed refreshes in a row (LiveUpdates.failuresBeforeOfflineNotice; the
            # foreground poll retries every 15 s): each pull to refresh is one more.
            started = time.monotonic()
            while not facts['notice'] and time.monotonic() - started < 90:
                facts['notice'] = self.refresh('Schedule').has('Offline')
                if not facts['notice']:
                    time.sleep(5)
            facts['notice_seconds'] = round(time.monotonic() - started, 1)
            assert facts['notice'], 'no "Offline" notice with the network off (90 s of pulls)'

    def back_online(self, detail):
        """Network on: the app catches up on what changed meanwhile (its retry poll, else a pull)."""
        title, item = detail.get('title'), detail.get('item')
        self.phone.network(True)
        out, started = {}, time.monotonic()
        self.tab('Updates' if self.screen().nav('Updates') else 'Home')
        while time.monotonic() - started < 60:  # every 15 s while the last refresh failed (LiveUpdates.pollIntervalMs)
            if self.screen().has(title):
                out.update(via='poll', poll_seconds=round(time.monotonic() - started, 1))
                break
            time.sleep(3)
        out['seconds'], _ = self.eventually(f'the update sent offline "{title}"',
                                            lambda: self.tab('Updates').has(title), 'Updates')
        if item:
            self.eventually(f'{item} (renamed offline)', lambda: self.top_row(item), 'Schedule')
        out['notice_gone'] = not self.screen().has('Offline')
        return out

    def follow(self, timeout, tasks=()):
        """Check each console step the web participant finishes, until the last one or the web's health step; while
        there's nothing to check, run the next of `tasks` (the tour). A step it finished before this phone's app.ready
        (the edits go ahead with the first ready phone) is skipped as late."""
        tasks = list(tasks)
        seq, handled, deadline = 0, set(), time.monotonic() + timeout
        ready_seq = self.rec.seqs.get('app.ready') or 0
        steps, offline = CONSOLE_STEPS + LIVE_STEPS, None
        while time.monotonic() < deadline and len(handled) < len(steps):
            marks = self.api.marks(seq)
            web = {}
            for m in marks:
                seq = max(seq, m['seq'])
                if m['participant'] == 'web':
                    web[m['step']] = m
            checked = False
            for step in steps:
                m = web.get(step)
                if step == 'live.offline' and m and m['status'] == 'reached' and offline is None:
                    offline = True  # the web waits for app.offline before it changes anything
                    self.go_offline()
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
                    if step == 'live.offline':
                        if not offline:
                            raise Skip('the web finished the offline step before this phone went offline')
                        facts.update(self.back_online(m['detail'] or {}))
                    elif step in LIVE_STEPS:
                        facts.update(self.live_check(step, m['detail'] or {}))
                        if facts.get('via') == 'push':
                            self.via_push.append(step)
                    else:
                        facts.update(self.check(step, m['detail'] or {}))
            if 'after.health' in web or 'apps.done' in web:
                break
            if tasks and not checked:
                tasks.pop(0)()  # the web has nothing for this phone right now: the next screens of the tour
            elif not checked:
                time.sleep(FOLLOW_EVERY)
        if offline:
            self.phone.network(True)  # whatever happened
        for step in steps:
            if step not in handled:
                self.rec.skip(step, 'the web participant never finished this step')
        for task in tasks:  # the tour's rest, if the web finished first
            task()
        with self.rec.step('app.push.content_updated', shot=False) as facts:
            # A live change reached the app with no touch: the silent content_updated push (FCM) refreshed it.
            if not FCM:
                raise Skip(NO_PUSH)
            facts['via_push'] = ', '.join(self.via_push) or 'none'
            assert self.via_push, f'no live change arrived by push within {PUSH_WINDOW} s (each came by pull)'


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
            for step in ('app.ready',) + CONSOLE_STEPS + LIVE_STEPS:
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
