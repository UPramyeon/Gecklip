"""Validate Android color literals before resource compilation."""
import re
from pathlib import Path
import xml.etree.ElementTree as ET

res = Path('app/src/main/res')
hex_color = re.compile(r'#(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})')
errors = []
colors = {}
files = sorted(res.rglob('*.xml'))
for path in files:
    root = ET.parse(path).getroot()
    for element in root.iter():
        values = list(element.attrib.values())
        if element.text:
            values.append(element.text.strip())
        for value in values:
            if value.startswith('#') and not hex_color.fullmatch(value):
                errors.append(f"{path} {element.get('name',element.tag)} invalid color {value!r}")
    if path.name == 'colors.xml':
        colors[path.parent.name] = {e.attrib['name'] for e in root.findall('color')}
if not colors.get('values') or colors.get('values-night') != colors['values']:
    errors.append('Check light and dark color definitions')
if errors:
    raise SystemExit('\n'.join(errors))
print(f'{len(files)} XML resources, {sum(map(len,colors.values()))} color definitions checked')


def luminance(rgb):
    assert re.fullmatch(r'#[0-9a-fA-F]{6}', rgb), rgb
    channels = [int(rgb[i:i+2], 16) / 255 for i in (1, 3, 5)]
    linear = [x/12.92 if x <= 0.04045 else ((x+0.055)/1.055)**2.4 for x in channels]
    return sum(v*w for v, w in zip(linear, (0.2126, 0.7152, 0.0722)))


pairs = {
    'address_ink': ['address_fill', 'selection', 'input_bg', 'private_bg'],
    'secondary': ['toolbar_bg', 'soft', 'input_bg', 'private_bg', 'address_fill'],
    'input_text': ['soft', 'toolbar_bg', 'input_bg', 'overview_bg'],
    'accent': ['input_bg', 'soft', 'address_fill'],
    'private_ink': ['private_bg'],
    'action_text': ['primary_action'],
}
for mode in ('values', 'values-night'):
    palette = {e.attrib['name']: luminance(e.text)
               for e in ET.parse(res / mode / 'colors.xml').getroot().findall('color')}
    for ink, surfaces in pairs.items():
        for surface in surfaces:
            dark, light = sorted((palette[ink], palette[surface]))
            ratio = (light + 0.05) / (dark + 0.05)
            if ink == 'address_ink':
                print(f'{mode} {ink} on {surface}: {ratio:.2f}:1')
            if ratio < 4.5:
                raise SystemExit(f'Low contrast: {mode} {ink} on {surface}: {ratio:.2f}')

xml = '\n'.join(p.read_text() for p in files + [res.parent / 'AndroidManifest.xml'])
kt = '\n'.join(p.read_text() for p in res.parent.rglob('*.kt'))
for kind in ('drawable', 'color', 'id', 'layout', 'string', 'plurals', 'style'):
    names = {p.stem for p in (res / kind).glob('*.xml')}
    names.update(re.findall(fr'<{kind} name="([\w.]+)"', xml))
    if kind == 'id':
        names.update(re.findall(r'@\+id/(\w+)', xml))
    refs = set(re.findall(fr'@{kind}/([\w.]+)', xml))
    refs.update(re.findall(fr'(?<!android\.)R\.{kind}\.(\w+)', kt))
    if refs - names:
        raise SystemExit(f'Missing {kind} resources: {refs - names}')

fmt_re = re.compile(r'%(?:\d+\$)?[-+# 0,(]*\d*(?:\.\d+)?[a-zA-Z%]')
strings_by_locale = {}
plurals_by_locale = {}
for loc in ('values', 'values-ko'):
    p = res / loc / 'strings.xml'
    if not p.exists():
        raise SystemExit(f'Missing {p}')
    root = ET.parse(p).getroot()
    entries = {}
    for e in root.findall('string'):
        name = e.attrib['name']
        if name in entries:
            raise SystemExit(f'Duplicate string {name} in {p}')
        entries[name] = e.text or ''
    strings_by_locale[loc] = entries

    p_entries = {}
    for e in root.findall('plurals'):
        name = e.attrib['name']
        if name in p_entries:
            raise SystemExit(f'Duplicate plurals {name} in {p}')
        items = {}
        for item in e.findall('item'):
            qty = item.attrib['quantity']
            if qty in items:
                raise SystemExit(f'Duplicate quantity {qty} for plurals {name} in {p}')
            items[qty] = item.text or ''
        p_entries[name] = items
    plurals_by_locale[loc] = p_entries

en_keys = set(strings_by_locale['values'])
ko_keys = set(strings_by_locale['values-ko'])
if en_keys != ko_keys:
    raise SystemExit(f'String key mismatch: en-only={en_keys - ko_keys}, ko-only={ko_keys - en_keys}')
for key in sorted(en_keys):
    en_fmt = sorted(m for m in fmt_re.findall(strings_by_locale['values'][key]) if m != '%%')
    ko_fmt = sorted(m for m in fmt_re.findall(strings_by_locale['values-ko'][key]) if m != '%%')
    if en_fmt != ko_fmt:
        raise SystemExit(f'Format specifier mismatch for {key}: en={en_fmt} ko={ko_fmt}')

en_pkeys = set(plurals_by_locale['values'])
ko_pkeys = set(plurals_by_locale['values-ko'])
if en_pkeys != ko_pkeys:
    raise SystemExit(f'Plurals key mismatch: en-only={en_pkeys - ko_pkeys}, ko-only={ko_pkeys - en_pkeys}')
for key in sorted(en_pkeys):
    fmts = set()
    for loc in ('values', 'values-ko'):
        for qty, text in plurals_by_locale[loc][key].items():
            fmts.add((loc, qty, tuple(sorted(m for m in fmt_re.findall(text) if m != '%%'))))
    unique_fmts = {f[2] for f in fmts}
    if len(unique_fmts) != 1:
        raise SystemExit(f'Format specifier mismatch for plurals {key}: {sorted(fmts)}')

print(f'Resource references, contrast, {len(en_keys)} EN/KO strings, and {len(en_pkeys)} plurals passed')
