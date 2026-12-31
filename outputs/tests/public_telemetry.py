"""Run both deployed web handlers with synthetic requests and no AWS network."""
from pathlib import Path
from textwrap import dedent
from unittest.mock import patch,MagicMock
import json,os,io,hashlib
base=Path(__file__).resolve().parents[1]
for site,domain,f in [('Founder','gabrielisntcrazy.com','prod/Regional.yml'),('ProjectGee','projectgee.com','gee-com/Site.yml')]:
 src=(base/'AWS'/f).read_text()
 line=src.split('AccessLogSettings:',1)[1].split('Format: ',1)[1].splitlines()[0]
 assert all(v in line for v in ['responseLength','integrationLatency','responseLatency','routeKey','integrationStatus'])
 assert not any(v in line.lower() for v in ['sourceip','queryst','useragent','context.path','cookie','referer','headers','rawpath'])
 assert 'RetentionInDays: 30' in src
 if site=='Founder':
  stage=src.split('  Stage:\n',1)[1].split('    Properties:',1)[0]
  assert 'DependsOn: [AnswerRoute, BrowserHealth]' in stage, 'Create both throttled routes before updating the stage'
  dash=json.loads(src.split('DashboardBody: !Sub |',1)[1].split('  BrowserHealth:',1)[0])
  assert len([w for w in dash['widgets'] if w['type']=='metric'])==6
 ns={}
 db=MagicMock()
 with patch('boto3.client',return_value=db):
  exec(dedent(src.split('ZipFile: |\n',1)[1].split('\n  Invoke:')[0]),ns)
 h={'origin':'https://'+domain,'x-gee-health':'1','content-type':'text/plain','sec-fetch-site':'same-origin'}
 def send(body='vn001x',status=204,headers=None,**kw):
  evt=dict(rawPath='/statistics/health',requestContext=dict(domainName=domain,http=dict(method='POST',sourceIp='203.0.113.7')),headers=h if headers is None else headers,body=body)
  evt.update(kw)
  with patch('builtins.print') as log:
   resp=ns['handler'](evt,None)
  assert resp['statusCode']==status and 'cookies' not in resp
  logs=str(log.call_args_list)
  assert not any(word in logs for word in ('private-text','203.0.113.7','user-agent','example.org','email@','/statistics/','datatest'))
  m=json.loads(log.call_args.args[0])
  assert m['Site']==site and m['Status']==status and m['Requests']==1 and m['HandlerMs']>=0
  desc=m['_aws']['CloudWatchMetrics'][0]
  assert desc['Namespace']=='ProjectGee/PublicWeb' and desc['Dimensions']==[['Site']]
  assert all(type(m[d['Name']]) in (int,float) for d in desc['Metrics'])
  if status!=204:assert not set(m)&{'BrowserLoads','PageLoads','AssetErrors','ScriptErrors','PromiseErrors'}
  return m
 m=send('vr001x')
 assert m['Reloads']==1 and m['SlowLoad']==100 and m['SlowDOM']==0 and 'SlowPaint' not in m
 assert send('vb1111')['HistoryNavigations']==1
 for kind,key in [('script','ScriptErrors'),('resource','AssetErrors'),('promise','PromiseErrors')]:
  assert send(kind)[key]==1
 for raw in ['','private-text','email@','vn0000\n','vaxx10','vn0000a','script ','🔥',None]:send(raw,400)
 for extra in [{'origin':'https://example.org'},{'dnt':'1'},{'sec-gpc':'1'},{'cookie':'private-text'},{'x-gee-health':'0'},{'content-type':'text/html'},{'sec-fetch-site':'cross-site'}]:send('vn1111',403,{**h,**extra})
 for arg in [dict(cookies=['private-text']),dict(rawQueryString='private-text'),dict(isBase64Encoded=True)]:send('vn1111',403,**arg)
 send('datatest',404,rawPath='/private-text',requestContext=dict(domainName=domain,http=dict(method='GET')))
 assert not db.update_item.called and not db.put_item.called
 with patch('builtins.print',side_effect=RuntimeError('private-text')):
  res=ns['handler'](dict(rawPath='/statistics/health',requestContext=dict(domainName=domain,http=dict(method='POST')),headers=h,body='vn1111'),None)
  assert res['statusCode']==204
 if site=='ProjectGee':
  db.get_item.return_value={'Item':{'visits':{'N':'42'}}}
  db.update_item.return_value={'Attributes':{'visits':{'N':'43'}}}
  with patch.dict(os.environ,COUNTS='daily',VISITORS='visits'),patch('builtins.print'):
   for kind in ('guide','story','sources','about','privacy'):
    db.reset_mock()
    evt=dict(rawPath='/statistics/restore',body=kind,headers=h,requestContext=dict(domainName=domain,http=dict(method='POST')))
    assert ns['handler'](evt,None)['statusCode']==200
    db.update_item.assert_called_once()
    written=db.update_item.call_args.kwargs
    assert written['TableName']=='daily' and 'gee_'+kind in written['UpdateExpression'] and 'gee_restores' in written['UpdateExpression']
   assert ns['handler'](dict(evt,body='entry'),None)['statusCode']==400
   db.update_item.assert_called_once()
   assert ns['handler'](dict(evt,body=None),None)['statusCode']==200
   assert db.update_item.call_count==3
  assert 'navigator.globalPrivacyControl' in ns['DIAGNOSTICS']
  assert not any(word in ns['DIAGNOSTICS'] for word in ['location.','userAgent','clipboard','cookie','localStorage','geolocation','e.message','e.reason','sessionStorage'])
  assert ns['DIAGNOSTICS']==first
 else:
  first=ns['DIAGNOSTICS']
 assert "report(code==='resource'?failure:code)" in ns['DIAGNOSTICS']
 db.reset_mock()
 for code,metric in [('r-logo','LogoErrors'),('r-icon','IconErrors'),('r-css','StylesheetErrors'),('r-image','ImageErrors')]:
  m=send(code)
  assert m['AssetErrors']==m[metric]==1
  send(code,403,headers={'sec-gpc':'1'})
  send(code,403,headers={'dnt':'1'})
 send('r-other',400)
 import base64,struct
 for path in ['/favicon.ico','/apple-touch-icon.png','/apple-touch-icon-precomposed.png']:
  def icon(verb):
   with patch('builtins.print') as messages:
    result=ns['handler'](dict(rawPath=path,requestContext=dict(domainName=domain,http=dict(method=verb))),None)
   event=json.loads(messages.call_args.args[0])
   assert event['Operation']=='asset' and 'PageLoads' not in event
   return result
  head=icon('HEAD')
  response=icon('GET')
  assert head['statusCode']==response['statusCode']==200 and not head['body']
  assert response['isBase64Encoded'] and not head.get('isBase64Encoded')
  headers={k.lower():v for k,v in response['headers'].items()}
  assert headers['cache-control']==head['headers'].get('cache-control',head['headers'].get('Cache-Control'))=='public, max-age=86400'
  assert headers['content-type']==head['headers'].get('content-type',head['headers'].get('Content-Type'))
  data=base64.b64decode(response['body'],validate=True)
  if path.endswith('.ico'):
   assert headers['content-type']=='image/x-icon'
   assert struct.unpack('<HHHBBBBHHII',data[:22])==(0,1,1,32,32,0,0,1,32,len(data)-22,22)
   data=data[22:]
   size=32
  else:
   assert headers['content-type']=='image/png'
   size=180
  assert data[:8]==b'\x89PNG\r\n\x1a\n' and struct.unpack('>II',data[16:24])==(size,size)
 assert not db.get_object.called and not db.update_item.called
 print(site,'timing buckets, error codes, aggregate-only metrics, origin and privacy checks passed')
