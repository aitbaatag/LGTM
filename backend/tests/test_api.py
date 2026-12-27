"""Run the public demo snippets. Successful examples publish to the project's IPFS node."""
import json
import re
import subprocess
from pathlib import Path
from urllib.request import Request, urlopen
from urllib.error import HTTPError

root = Path(__file__).resolve().parents[2]
api = 'http://127.0.0.1:8088/api/v1/executions'
cases = [('rust', 'main.rs', 'fn main() { println!("hi"); }')]
examples = (root / 'frontend/src/app/languages.ts').read_text()
for lang, filename, source in re.findall(r'id: "(c|go|java|python)",\s+name: "[^"]+",\s+file: "([^"]+)",[^\x60]*?source: `([^`]+)`', examples):
    cases.append((lang, filename, source.replace('\\\\', '\\')))
assert len(cases) == 5

def execute(lang, source):
    req = Request(api, json.dumps(dict(language=lang, source=source)).encode(),
                  {'Content-Type': 'application/json'})
    with urlopen(req, timeout=42) as response:
        return json.load(response)

for lang, filename, source in cases:
    result = execute(lang, source)
    print(lang, result['status'], result['timings'], result['stderr'][:250], flush=True)
    assert result['status'] == 'SUCCESS' and result['stdout'] and result['traceId']
    cid = result['ipfs']['cid']
    for name, text in ((filename,source), ('output.txt',result['stdout'])):
        actual = subprocess.check_output(['docker','compose','-f','compose.dev.yaml','exec','-T',
            'ipfs','ipfs','--offline','cat',f'/ipfs/{cid}/{name}'],cwd=root)
        assert actual == text.encode(), name
    error = execute(lang, 'invalid syntax !!!')
    assert error['status'] == 'COMPILE_ERROR' and not error['ipfs']
try:
    execute('unknown', 'invalid')
except HTTPError as err:
    assert err.code == 400
else:
    raise AssertionError('Unsupported language accepted')
print('Verified all five languages, IPFS file contents and invalid requests.')
