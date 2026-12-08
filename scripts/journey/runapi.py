"""The customer journey's run API and step recorder for the Android participant (attnd-web docs/system/journey.md →
Participant protocol). Standard library only; CI code, never part of the app.

The run key goes in `X-Journey-Key` (and `Authorization: Bearer`): a proxy in front of dev.attnd.app may own
`Authorization` for that host, so the server reads either.
"""
import json
import os
import time
import traceback
import urllib.error
import urllib.request
from contextlib import contextmanager
from datetime import datetime, timezone

PARTICIPANT = 'android'
USER_AGENT = 'attnd-ci journey-android/1'


class Skip(Exception):
    """The step can't run (an earlier step failed, the web participant skipped it, the platform can't): skipped."""


def http(method, url, *, body=None, headers=None, timeout=60):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={
        'Content-Type': 'application/json', 'User-Agent': USER_AGENT, **(headers or {})})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read()
            return resp.status, (json.loads(raw) if raw and 'json' in resp.headers.get('Content-Type', '') else raw)
    except urllib.error.HTTPError as exc:
        raw = exc.read()
        try:
            return exc.code, json.loads(raw)
        except ValueError:  # an HTML error page: keep its start for the report
            return exc.code, raw[:300].decode('utf-8', 'replace')


class RunApi:
    """/journey/api/runs/<run>/… on dev."""

    def __init__(self, server, key, token):
        self.base, self.key, self.token = server.rstrip('/') + '/journey/api/runs/', key, token

    def call(self, method, path='', body=None):
        status, data = http(method, f'{self.base}{self.token}/{path}', body=body,
                            headers={'X-Journey-Key': self.key, 'Authorization': f'Bearer {self.key}'})
        if status >= 400:
            raise RuntimeError(f'run API {method} {path or "/"}: HTTP {status} {str(data)[:200]}')
        return data

    def run(self):
        return self.call('GET')

    def marks(self, since=0):
        return self.call('GET', f'marks/?since={int(since)}')['marks']

    def mark(self, step, status, detail=None):
        try:
            return self.call('POST', 'marks/', {'participant': PARTICIPANT, 'step': step, 'status': status,
                                                'detail': detail or {}})
        except Exception as exc:  # a lost mark never stops the participant; printed for the log
            print(f'  (mark {step} {status} not saved: {exc})')
            return None


class AttendeeApi:
    """The apps' API v2 with the dev static key: only the dry run's stand-in phone uses it."""

    def __init__(self, server, key, device_id):
        self.base, self.key, self.device = server.rstrip('/') + '/api/v2/', key, device_id

    def _h(self):
        return {'Authorization': f'Bearer {self.key}', 'X-Device-Id': self.device}

    def lookup(self, code):
        status, data = http('GET', f'{self.base}events/lookup/?q={urllib.request.quote(code)}', headers=self._h())
        if status != 200:
            raise AssertionError(f'lookup {code}: HTTP {status} {str(data)[:200]}')
        return data.get('event') or data

    def join(self, event_id, preview_token=None):
        body = {'device_id': self.device, 'platform': 'android', 'app_version': 'journey-android-dry'}
        if preview_token:
            body['preview_token'] = preview_token
        status, data = http('POST', f'{self.base}events/{event_id}/join/', body=body, headers=self._h())
        if status >= 400:
            raise AssertionError(f'join: HTTP {status} {str(data)[:200]}')
        return data

    def bundle(self, event_id):
        status, data = http('GET', f'{self.base}events/{event_id}/bundle/', headers=self._h())
        if status != 200:
            raise AssertionError(f'bundle: HTTP {status} {str(data)[:200]}')
        return data


class Recorder:
    """Each step: a `reached` mark, then `done` / `failed` / `skipped` with its facts, a screenshot, results.json and
    the GitHub step summary (summary.md)."""

    def __init__(self, api, out, device):
        self.api, self.out, self.device = api, out, device
        self.results = []
        self.seqs = {}  # step → the seq of its final mark (app.ready's tells which web steps came before it)
        os.makedirs(os.path.join(out, 'screens'), exist_ok=True)

    @contextmanager
    def step(self, name, *, shot=True):
        started = time.monotonic()
        record = {'step': name, 'status': 'passed', 'detail': '', 'facts': {},
                  'started': datetime.now(timezone.utc).isoformat(timespec='seconds')}
        print(f'▶ {name}', flush=True)
        self.api.mark(name, 'reached')
        try:
            yield record['facts']
        except Skip as exc:
            record.update(status='skipped', detail=str(exc))
        except Exception as exc:
            record.update(status='failed', detail=f'{type(exc).__name__}: {str(exc)[:600]}')
            traceback.print_exc()
        record['seconds'] = round(time.monotonic() - started, 1)
        record['screenshot'] = ''
        if shot and record['status'] in ('passed', 'failed'):
            record['screenshot'] = self.device.screenshot(
                os.path.join(self.out, 'screens', f'{len(self.results) + 1:02d}-{name.replace(".", "-")}.png'))
            if record['screenshot']:
                record['screenshot'] = os.path.relpath(record['screenshot'], self.out)
        self.results.append(record)
        icon = {'passed': '✓', 'failed': '✗', 'skipped': '–'}[record['status']]
        print(f'  {icon} {name} {record["status"]} in {record["seconds"]} s {record["detail"][:300]}', flush=True)
        status = {'passed': 'done', 'failed': 'failed'}.get(record['status'], 'skipped')
        self.seqs[name] = (self.api.mark(name, status, {'seconds': record['seconds'], 'detail': record['detail'][:300],
                                     **{k: v for k, v in record['facts'].items()
                                        if isinstance(v, (int, float, str, bool))}}) or {}).get('seq')

    def skip(self, name, reason):
        with self.step(name, shot=False):
            raise Skip(reason)

    def totals(self):
        out = {'passed': 0, 'failed': 0, 'skipped': 0}
        for r in self.results:
            out[r['status']] += 1
        return out

    def write(self, token, extra=None):
        totals = self.totals()
        with open(os.path.join(self.out, 'results.json'), 'w') as fh:
            json.dump({'run': token, 'participant': PARTICIPANT, 'totals': totals, 'steps': self.results,
                       **(extra or {})}, fh, indent=1, default=str)
        lines = [f'## Customer journey · android · run `{token}`', '',
                 f'{totals["passed"]} passed · {totals["failed"]} failed · {totals["skipped"]} skipped', '',
                 '| | Step | Time | Detail |', '|---|---|---:|---|']
        for r in self.results:
            icon = {'passed': '✅', 'failed': '❌', 'skipped': '⏭️'}[r['status']]
            detail = r['detail'] or ', '.join(f'{k} {v}' for k, v in r['facts'].items()
                                              if isinstance(v, (int, float, str)) and len(str(v)) < 60)
            lines.append(f'| {icon} | `{r["step"]}` | {r["seconds"]} s | {detail[:200].replace("|", "/")} |')
        with open(os.path.join(self.out, 'summary.md'), 'w') as fh:
            fh.write('\n'.join(lines) + '\n')
        return totals
