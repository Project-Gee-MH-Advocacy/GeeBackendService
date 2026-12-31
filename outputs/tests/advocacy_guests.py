"""Validate the public sign-in detail report with fictional events only."""
import json,os
from pathlib import Path
from textwrap import dedent
from unittest.mock import patch,MagicMock
src=(Path(__file__).resolve().parents[1]/'AWS/prod/Regional.yml').read_text()
program=dedent(src.split('ZipFile: |\n')[2].split('\n  AdvocacyActivity:')[0])
t=1850000000
class Logs:
 def filter_log_events(self,**opts):
  assert opts['logGroupName'] in ('/project-g/public/static','/project-g/public/http')
  assert opts['startTime']==(t//86400-29)*86400000
  if 'nextToken' not in opts:return {'nextToken':'2','events':[]}
  def entry(m):return {'timestamp':1000*t-5200,'message':json.dumps(m)}
  if opts['logGroupName'].endswith('http'):
   m=dict(id='request-private',route='POST /rights',time=str(t-6),status='303',latency='33',bytes='0',backendMs='25',backendStatus='200')
   return {'events':[entry(m),entry(dict(m,id='logout'))]}
  m=dict(action='guest-access',request='request-private',waiver='2026-12-30.1',site=2,page=1,nickname='private')
  return {'events':[entry(m),entry(dict(m,request='unknown',site=0,page=0)),entry(dict(m,page='private'))]}
ns={}
with patch('boto3.client',return_value=Logs()),patch('time.time',return_value=t):
 exec(program,ns)
 report=ns['handler']({'report':'advocacy-guests-v1'},None)
 assert 'private' not in json.dumps(report)
 assert report['incomplete'] and report['rows']==[[1000*t-5200,2,1,1,303,33,0,25,200],[1000*t-5200,0,0,1,None,None,None,None,None]]
 try:ns['handler']({'report':'advocacy-guests-v1','group':'unknown'},None)
 except ValueError:pass
 else:raise AssertionError()
handler=dedent(src.split('ZipFile: |\n')[1].split('\n  Invoke:')[0])
with patch('boto3.client',return_value=MagicMock()),patch.dict(os.environ,GUESTS='fake',COUNTS='fake'):
 ns={}
 exec(handler,ns)
 for ref,code in [('https://gabrielisntcrazy.com/landing?private',1),('https://gabrielisntcrazy.com/get-help/#private',2),('https://gabrielisntcrazy.com.evil/landing',0),('',0)]:
  host='gabrielisntcrazy.com'
  event=dict(headers={'content-type':'application/x-www-form-urlencoded','origin':'https://'+host,'referer':ref},requestContext=dict(domainName=host,http=dict(method='POST'),requestId='check'),rawPath='/rights',body='nickname=private&role=3&waiver=2026-12-30.1&rights=yes')
  with patch('builtins.print') as log:response=ns['handler'](event,None)
  assert response['statusCode']==303
  items=[json.loads(e.args[0]) for e in log.call_args_list if e.args[0].startswith('{')]
  assert items[0]=={'action':'guest-access','request':'check','waiver':'2026-12-30.1','site':1,'page':code}
  assert 'private' not in str(items) and items[-1]['GuestEntries']==1
print('Sign-in details, exact correlation, partial logs and source privacy passed')
