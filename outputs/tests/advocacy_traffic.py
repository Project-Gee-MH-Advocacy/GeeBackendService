"""Traffic evidence uses synthetic headers and in-memory clients only."""
from pathlib import Path
import json,os
from textwrap import dedent
from unittest.mock import MagicMock,patch
root=Path(__file__).resolve().parents[1]
regional=(root/'AWS/prod/Regional.yml').read_text()
with patch('boto3.client',return_value=MagicMock()),patch.dict(os.environ,GUESTS='fake',COUNTS='fake'):
 for host,f in [('projectgee.com','AWS/gee-com/Site.yml'),('gabrielisntcrazy.com','AWS/prod/Regional.yml')]:
  ns={}
  exec(dedent((root/f).read_text().split('ZipFile: |\n')[1].split('\n  Invoke:')[0]),ns)
  fn=ns['traffic_hints']
  h={'user-agent':'private HeadlessChrome/999','sec-fetch-mode':'navigate','sec-fetch-user':'?1','sec-fetch-dest':'document','sec-fetch-site':'cross-site','referer':'https://private.org/private'}
  event={'headers':h,'requestContext':{'domainName':host,'http':{'protocol':'HTTP/2','sourceIp':'203.0.113.42','method':'GET'}},'rawPath':'/'}
  assert fn(event)=={'Traffic':[4,1,1,3,1,1,1]}
  for key in ['dnt','sec-gpc']:assert fn(dict(event,headers={**h,key:'1'}))=={}
  for agent,code in [('Googlebot/1',2),('Discordbot',3),('UptimeRobot',4),('curl/8',5),('Browser/1',0)]:
   assert fn(dict(event,headers={**h,'user-agent':agent}))['Traffic'][1]==code
  other='gabrielisntcrazy.com' if host=='projectgee.com' else 'projectgee.com'
  for site,n in [('same-origin',2),('same-site',3),('none',1),('cross-site',4),('private',0)]:
   assert fn(dict(event,headers={**h,'sec-fetch-site':site}))['Traffic'][0]==n
  for ref,n in [('https://www.'+other+'/private',5),('https://'+other+'.fake/',4),('https://'+other+'@fake/',4)]:
   assert fn(dict(event,headers={**h,'referer':ref}))['Traffic'][0]==n
  assert fn(dict(event,headers={'user-agent':None}))=={}
  def collect(evt):
   with patch('builtins.print') as log:ns['handler'](evt,None)
   data=' '.join(e.args[0] for e in log.call_args_list)
   assert all(term not in data for term in ('private','Headless','203.0.113','/rights','https://','googlebot'))
   return [json.loads(e.args[0]) for e in log.call_args_list if e.args[0].startswith('{')]
  def serve(event,context,values):
   values.update(PageLoads=1,operation='entry')
   return {'statusCode':200}
  with patch.dict(ns,serve=serve):
   m=collect(event)[-1]
   assert m['Traffic']==fn(event)['Traffic']
   assert 'Traffic' not in [x['Name'] for x in m['_aws']['CloudWatchMetrics'][0]['Metrics']]
   assert 'Traffic' not in collect(dict(event,headers={**h,'dnt':'1'}))[-1]
   assert 'Traffic' not in collect(dict(event,rawPath='/statistics/health'))[-1]
  if host=='gabrielisntcrazy.com':
   h.update({'origin':'https://'+host,'referer':'https://'+host+'/get-help?private','content-type':'application/x-www-form-urlencoded','sec-fetch-site':'same-origin'})
   event.update(rawPath='/rights',body='nickname=private&role=3&waiver=2026-12-30.1&rights=yes')
   event['requestContext'].update(requestId='test')
   event['requestContext']['http']['method']='POST'
   items=collect(event)
   assert items[0]['page']==2 and items[0]['Traffic']==items[-1]['Traffic']==[2,1,1,3,1,1,1]
   assert all('Traffic' not in item for item in collect(dict(event,headers={**h,'sec-gpc':'1'})))
 ns={}
 exec(dedent(regional.split('ZipFile: |\n')[2].split('\n  AdvocacyActivity:')[0]),ns)
 hints=[2,1,1,3,1,1,1]
 assert ns['traffic_fields']({})==[] and ns['traffic_fields']({'Traffic':hints})==[hints]
 for bad in (['private',1,1,1,1,1,1],[1]*6,[1]*8,[0]*7,[7]*7,'private'):
  try:ns['traffic_fields']({'Traffic':bad})
  except ValueError:pass
  else:raise AssertionError()
 rows=[[0]*9+[hints],[1]*9]
 assert ns['traffic_split'](rows)==[hints,None] and rows==[[0]*9,[1]*9]
print('Both sites passed traffic source, automation, guest, opt-out and redaction checks')
