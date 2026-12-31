"""Exercise the packaged public handlers in a browser without accessing production."""
import base64
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
from textwrap import dedent
from unittest.mock import MagicMock, patch

tests = Path(__file__).resolve().parent
icons = ['/favicon.ico', '/apple-touch-icon.png', '/apple-touch-icon-precomposed.png']

def fixture(folder, patient, founder, page):
    template = 'gee-com/Site.yml' if patient else 'prod/Regional.yml'
    text = (tests.parent / 'AWS' / template).read_text()
    source = dedent(text.split('ZipFile: |\n')[1].split('\n  Invoke:')[0])
    host = 'projectgee.com' if patient else 'gabrielisntcrazy.com'
    key = 'gee-com/' + hashlib.sha256(page).hexdigest() + '.html'
    db = MagicMock()
    db.get_item.return_value = {'Item': {'visits': {'N': '42'}}}
    db.update_item.return_value = {'Attributes': {'visits': {'N': '43'}}}
    def load(**kw):
        if patient:
            assert kw['Key'] == key
            data = page
        else:
            assert kw['Key'] in ('index.html', 'style.css', 'Project-G.svg')
            data = (founder / kw['Key']).read_bytes()
        return {'Body': io.BytesIO(data)}
    db.get_object.side_effect = load
    responses = {}
    start = '/' if patient else '/landing'
    routes = [start, '/my-story', '/rights/why-gee', '/rights/data-sources', '/rights/privacy']
    routes += ['/rights', '/rights/how-it-works', '/get-help'] if patient else ['/style.css', '/Project-G.svg']
    with patch.dict(os.environ, PAGE=key, BUCKET='fake', VISITORS='count', COUNTS='daily'), \
         patch('boto3.client', return_value=db):
        ns = {'print': lambda *args: None}
        exec(source, ns)
        for path in routes + icons + ['/missing-offline-only']:
            for preview in ([True, False] if path == start else [True]):
                db.reset_mock()
                event = dict(rawPath=path, headers={'sec-purpose': 'prefetch'} if preview else {},
                             requestContext=dict(domainName=host, http=dict(method='GET')))
                result = ns['handler'](event, None)
                if path == '/missing-offline-only':
                    assert result['statusCode'] == 404
                    continue
                assert result['statusCode'] == 200, (host, path, result['statusCode'])
                if preview:
                    db.update_item.assert_not_called()
                    assert '/statistics/health' not in result['body']
                else:
                    assert '/statistics/health' in result['body']
                if path in icons:
                    assert result['isBase64Encoded']
                    base64.b64decode(result['body'], validate=True)
                responses[path if preview else 'normal'] = result
    (folder / (host + '.json')).write_text(json.dumps(responses))

if __name__ == '__main__':
    with TemporaryDirectory() as tmp:
        for patient in [False, True]:
            fixture(Path(tmp), patient, Path(sys.argv[1]), Path(sys.argv[2]).read_bytes())
        subprocess.run(['node', str(tests / 'public_resources.cjs'), '--fixtures', tmp],
                       check=True, timeout=150)
