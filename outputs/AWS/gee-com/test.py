import os, hashlib, textwrap, io, re, json
from xml.etree import ElementTree
from unittest.mock import patch,MagicMock
from pathlib import Path
import subprocess, tempfile
base=Path(__file__).resolve().parent
with tempfile.TemporaryDirectory() as folder:
 page_file=Path(folder)/"gee-com.html"
 subprocess.run(["bash",str(base/"build.sh"),"patient",str(page_file)],check=True)
 page=page_file.read_bytes()
# Keep the article and the contact links in the guide on the same inbox.
contact=b'icareaboutyou@projectgee.com'
assert b'<a href="mailto:'+contact+b'">'+contact+b'</a>' in page
assert set(re.findall(rb'mailto:(icareaboutyou@[^"?]+)',page))=={contact}

# The default stage and route use two path components, with no HTTP method.
gateway=(base/'Site.yml').read_text()
assert 'RouteKey: $default' in gateway and 'StageName: $default' in gateway
assert ':${Api}/$default/$default' in gateway and ':${Api}/*/*/*' not in gateway

code=textwrap.dedent((base/'Site.yml').read_text().split('ZipFile: |\n')[1].split('\n  Invoke:')[0])
ns={}
s3,db=MagicMock(),MagicMock()
with patch('boto3.client',side_effect=[s3,db]):exec(code,ns)
os.environ.update(PAGE='gee-com/'+hashlib.sha256(page).hexdigest()+'.html',BUCKET='demo',VISITORS='combined',COUNTS='daily')
s3.get_object.return_value={'Body':io.BytesIO(page)}
db.get_item.return_value={'Item':{'visits':{'N':'999'}}}
db.update_item.return_value={'Attributes':{'visits':{'N':'1000'}}}
def request(path='/',method='GET',host='projectgee.com',**headers):
 return ns['handler'](dict(rawPath=path,requestContext=dict(domainName=host,http=dict(method=method)),headers=headers),None)
for host in ['projectgee.com','www.projectgee.com']:
 db.reset_mock()
 a=request(host=host)
 assert a['statusCode']==200 and 'id="visitorCount">1,000<' in a['body']
 assert db.update_item.call_count==2
 second,first=db.update_item.call_args_list
 assert first.kwargs['TableName']=='combined' and first.kwargs['Key']=={'site':{'S':'gee'}}
 assert 'gee_entry' in second.kwargs['UpdateExpression']
 assert 'set-cookie' not in a['headers'] and 'cookies' not in a
 nonces=re.findall(r'nonce="([^"]+)"',a['body'])
 assert len(nonces)==3 and len(set(nonces))==1 and nonces[0] in a['headers']['content-security-policy']
 assert a['body'].index("let failure='resource'")<a['body'].index('<link rel="icon"')
 assert 'href="/apple-touch-icon.png"' in a['body'] and 'href="/favicon.ico"' in a['body']
 assert '<meta name="apple-mobile-web-app-capable" content="yes">' in a['body']
 assert a['body'].count('<link rel="manifest" href="/manifest.webmanifest">')==1
 assert "manifest-src 'self'" in a['headers']['content-security-policy']
 manifest=request('/manifest.webmanifest',host=host)
 assert manifest['headers']['content-type'].startswith('application/manifest+json')
 app=json.loads(manifest['body'])
 assert app['display']=='fullscreen' and app['start_url']==app['scope']==app['id']=='/'
 assert app['shortcuts'][0]['url']=='/#gee'
 icon=request(app['icons'][0]['src'],host=host)
 assert icon['headers']['content-type'].startswith('image/svg+xml')
 svg=ElementTree.fromstring(icon['body'])
 assert svg.tag=='{http://www.w3.org/2000/svg}svg' and svg.get('width')==svg.get('height')=='512'
 for path in ['/manifest.webmanifest',*[item['src'] for item in app['icons']]]:
  assert request(path,method='HEAD',host=host)['body']==''
  assert request(path,method='POST',host=host)['statusCode']==405
  assert request(path,host='not-allowed.test')['statusCode']==404
 assert db.update_item.call_count==2
 preview=request(host=host,**{'sec-purpose':'prefetch'})['body']
 assert 'let retried=false' in preview and '/statistics/health' not in preview
 assert db.update_item.call_count==2
 assert request('/favicon.ico',method='POST',host=host)['statusCode']==405
 assert request('/apple-touch-icon.png',host='not-allowed.test')['statusCode']==404
 guide=request('/rights',host=host)['body']
 assert request('/rights/how-it-works',method='HEAD',host=host)['statusCode']==200
 kb=request('/rights/data-sources',host=host)['body']
 assert nonces[0] not in guide
 assert 'href="/rights">Explore my rights' in a['body'] and 'class="reader guide"' not in a['body']
 assert '<title>Know your rights | Project Gee</title>' in guide and 'class="reader guide"' in guide
 assert '<title>Data Sources (KB) | Project Gee</title>' in kb and 'id="results"' in kb
 assert all('class="hero"' not in doc for doc in [guide,kb])
 assert all(doc.count('<h1')==1 and '<!--GEE_PAGE-->' not in doc for doc in [a['body'],guide,kb])
 assert 'class="story-action" href="/my-story">My Personal Journey</a>' in a['body']
 story=request('/my-story',host=host)
 assert story['statusCode']==200 and not story.get('cookies')
 assert 'I began this story with five words.' in story['body'] and 'Help us spread the word.' in story['body']
 assert 'id="visitorCount">999<' in story['body'] and 'class="story-contact"' in story['body']
 assert 'localStorage' not in story['body'] and '<form' not in story['body']
 assert story['body'].count('src="data:image/jpeg;base64,')==6
 narrative,records=story['body'].split('<section class="story-source"',1)
 records='<section class="story-source"'+records
 assert 'least of your concerns' not in narrative.lower() and 'least of her concerns' not in narrative.lower()
 assert '<span>Lol</span>' not in narrative and 'My answer was three letters long.' not in narrative
 assert records.count('class="story-source"')==2
 assert records.count('class="source-back"')==4
 assert records.count('class="story-source" id="original-messages" data-nosnippet')==1
 assert records.count('class="story-source" id="original-email" data-nosnippet')==1
 messages,email=records.split('<section class="story-source" id="original-email"',1)
 email=email.split('</section>',1)[0]
 assert not re.search(r'[\w.+-]+@[\w.-]+|\b\d{6,}\b',messages)
 assert 'File [number withheld]' in messages
 assert email.count('class="mail-fields"')==1 and 'mailto:' not in email
 # Only the two address fields and the licence in the published letter are exceptions.
 rest,address_count=re.subn(r'<b>(?:From|To)</b><span>[\w.+-]+@[\w.-]+</span>','',email)
 rest,licence_count=re.subn(r'Commercial Pilot License Cert #CA\d{6}\b','',rest)
 assert (address_count,licence_count)==(2,1)
 assert not re.search(r'@|\b\d{6,}\b',rest)
 assert '<b>Date</b><time datetime="2026-12-24T19:27">December 24, 2026 7:27 PM</time>' in email
 assert email.count('<strong>')==2 and '<p class="letter-closing">Regards,<br>Gabriel</p>' in email
 assert 'class="source-link" href="#original-email"' in narrative
 assert 'class="source-link" href="#original-messages"' in narrative
 assert 'id="the-night-i-left-home"' in narrative
 assert records.count('[number withheld]')==1 and '[number withheld]' not in email
 assert 'RE: Seperation and next steps' in records
 assert all('class="story-source"' not in item for item in (a['body'],guide,kb))
 assert all('<!--GEE_ESSAY-->' not in item and 'class="gee-story"' not in item for item in (a['body'],guide,kb))
 assert request('/my-story',method='HEAD',host=host)['body']==''
 assert 'setInterval(()=>sync(),5000)' in story['body']
 for _ in range(3):
  current=request('/visitor-count',host=host)
  assert current['body']=='999' and current['headers']['cache-control']=='no-store'
  assert db.get_item.call_args.kwargs['ConsistentRead']
 assert db.update_item.call_count==5
 assert request('/',method='HEAD',host=host)['body']==''
 assert request('/',host=host,purpose='prefetch')['statusCode']==200
 assert request('/statistics/restore','POST',host,origin='https://example.org')['statusCode']==403
 assert request('/','POST',host)['statusCode']==405
 assert request(host='not-allowed.test')['statusCode']==404
 for path in ('/login','/admin','/legal','/auth','/api','/rights/private'):
  assert request(path,host=host)['statusCode']==404
 assert db.update_item.call_count==5
 assert request('/statistics/restore','POST',host,origin='https://'+host)['body']=='1,000'
 assert db.update_item.call_count==7 and 'gee_restores' in db.update_item.call_args_list[-2].kwargs['UpdateExpression']
db.reset_mock()
db.get_item.side_effect=RuntimeError()
with patch('builtins.print') as log:
 unavailable=request('/visitor-count')
 assert unavailable['statusCode']==204 and not unavailable['body']
 assert unavailable['headers']['cache-control']=='no-store'
 metrics=json.loads(log.call_args.args[0])
 assert metrics['CounterReads']==0 and metrics['CounterFailures']==1
db.update_item.assert_not_called()
db.get_item.side_effect=None
assert request('/visitor-count')['body']=='999'
db.update_item.side_effect=RuntimeError()
assert 'You deserve' in request()['body']
ns['page']=None
s3.get_object.return_value={'Body':io.BytesIO(b'wrong')}
assert request()['statusCode']==503
print('Both hosts, shared counts, CSP, denied routes, error handling passed')
