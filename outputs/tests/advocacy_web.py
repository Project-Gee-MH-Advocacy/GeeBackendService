"""Synthetic-only tests for the fixed public activity report."""
import io,json,os,sys,time
from pathlib import Path
from textwrap import dedent
from unittest.mock import MagicMock,patch
src=(Path(__file__).resolve().parents[1]/'AWS/prod/Regional.yml').read_text()
program=dedent(src.split('ZipFile: |\n')[2].split('\n  AdvocacyActivity:')[0])
ns={}
t=1800000000
class Logs:
 def filter_log_events(self,**opts):
  group=opts['logGroupName'].split('/')[-1]
  assert group in ('gee-com-http','http','static','gee-com-web') and opts['startTime']>=1000*(t-3600)
  if 'nextToken' not in opts:return {'nextToken':'2','events':[]}
  if opts['endTime']!=t*1000:return {'events':[]}
  m=dict(id='secret',time=str(1000*t-22),route='GET /private/secret',status='200',latency='34',bytes='145',backendMs='28',backendStatus='200')
  if group=='http':m['time']=str(t-1)
  if not group.endswith('http'):
   m.update(_aws={'Timestamp':1000*t-33,'CloudWatchMetrics':[{'Namespace':'ProjectGee/PublicWeb'}]},Operation='diagnostics',Site='Founder' if group=='static' else 'ProjectGee',Status=204,HandlerMs=0.12,Requests=1,BrowserLoads=1,SlowPaint=100,SlowDOM=0)
  bad=dict(m,Status=700,status='invalid')
  return {'events':[{'message':json.dumps(s)} for s in (m,bad)]}
with patch('boto3.client',return_value=Logs()),patch('time.time',return_value=t):
 exec(program,ns)
 for extra in ({'name':'secret'},{'query':'logs'},{'site':'other'}):
  try:r=ns['handler'](dict(report='advocacy-web-v1',**extra),None)
  except (ValueError,KeyError):continue
  assert not isinstance(r,dict) or 'streams' not in r
 out=ns['handler']({'report':'advocacy-web-v1'},None)
 assert 'secret' not in json.dumps(out)
 assert out['streams'][:2]==[[1,[[t*1000-delay,8,200,34,145,28,200]]] for delay in (22,1000)]
 assert out['streams'][2:]==[[1,[[t*1000-33,13,204,0.12,16,None,1,0,None]]]]*2
 how={'_aws':{'Timestamp':1000*t-40,'CloudWatchMetrics':[{'Namespace':'ProjectGee/PublicWeb'}]},
      'Site':'ProjectGee','Operation':'how','Status':200,'HandlerMs':4.2,'Requests':1,'PageLoads':1,
      'Traffic':[2,0,1,3,1,1,1]}
 record=ns['web_event']({'message':json.dumps(how)},2,(t-3600)*1000,t*1000)
 assert record==[1000*t-40,16,200,4.2,1,None,None,None,None,[2,0,1,3,1,1,1]]
 assert ns['web_kinds'][9]=='privacy' and ns['web_kinds'][10]=='guest' and ns['web_kinds'][15]=='preview'
 page=MagicMock()
 page.filter_log_events.side_effect=[{'events':[{'message':json.dumps(how)}]},{'events':[]}]
 assert ns['web_read'](page,2,t*1000)==[0,[record]]
 broken=MagicMock()
 broken.filter_log_events.side_effect=RuntimeError('secret')
 assert ns['web_read'](broken,1,t*1000)==[2,[]]
 loop=MagicMock()
 loop.filter_log_events.return_value={'events':[],'nextToken':'2'}
 assert ns['web_read'](loop,0,t*1000)==[1,[]]
print('Fixed streams, paging, redaction, rejected inputs and partial availability passed')
