#!/usr/bin/env python3
"""The "See it work" element boxes of one capture, from a `uiautomator dump` (scripts/ci/screenshots.sh, story mode).

    python3 scripts/ci/story_elements.py <ui.xml> <screenshot.png>  > <screenshot>.elements.json

Prints [{"id", "x", "y", "w", "h"}] in percent of the screenshot (attnd-web docs/web/see-it-work-story.md): every
node whose resource id is one of the app's element test tags (screenshot mode exposes test tags as resource ids:
`<screen>.<element>` such as `home.<section>`, `map.card`, `schedule.row`; the platform graph's element ids,
attnd-web docs/system/platform-graph.md), plus `live.activity` = the first notification row on the lock screen.
Where several nodes share a tag (a list's rows) the first one in the dump (the top one) is kept.
"""
import json
import re
import struct
import sys
import xml.etree.ElementTree as ET

BOUNDS = re.compile(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]')
# A test tag: no package prefix (the app's own resource ids are `com.arcu.attnd:id/…`), `<screen>.<element>`.
TAG = re.compile(r'^[a-z][a-z0-9-]*\.[A-Za-z0-9_.-]+$')


def png_size(path):
    with open(path, 'rb') as fh:
        head = fh.read(24)
    return struct.unpack('>II', head[16:24])


def boxes(xml_text, width, height):
    root = ET.fromstring(xml_text[xml_text.index('<'):])
    out = {}
    for node in root.iter('node'):
        rid = node.get('resource-id') or ''
        name = rid if TAG.match(rid) else None
        if name is None and rid.endswith(':id/expandableNotificationRow') and 'live.activity' not in out:
            name = 'live.activity'
        match = BOUNDS.match(node.get('bounds') or '')
        if not name or not match or name in out:
            continue
        x1, y1, x2, y2 = (int(v) for v in match.groups())
        if x2 <= x1 or y2 <= y1:
            continue
        out[name] = {'id': name, 'x': round(100 * x1 / width, 2), 'y': round(100 * y1 / height, 2),
                     'w': round(100 * (x2 - x1) / width, 2), 'h': round(100 * (y2 - y1) / height, 2)}
    return sorted(out.values(), key=lambda b: b['id'])


def main(argv):
    xml_path, png = argv[1], argv[2]
    width, height = png_size(png)
    text = open(xml_path, encoding='utf-8', errors='replace').read()
    if '<' not in text:
        print('[]')
        return 0
    print(json.dumps(boxes(text, width, height), indent=2))
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
