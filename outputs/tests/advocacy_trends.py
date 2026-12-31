"""Check anonymous counters, missing data and thresholds without writing to AWS."""
from pathlib import Path
from textwrap import dedent
from unittest.mock import patch,MagicMock
import os,json,time
root=Path(__file__).resolve().parents[1]
day=int(time.time())//86400
regional=(root/'AWS/prod/Regional.yml').read_text()
with patch.dict(os.environ,COUNTS='daily',VISITORS='counter'):
 for site,domain,prefix,src in [('Founder','gabrielisntcrazy.com','com_',regional),('ProjectGee','projectgee.com','gee_',(root/'AWS/gee-com/Site.yml').read_text())]:
  db=MagicMock()
  ns={}
  with patch('boto3.client',return_value=db):
   exec(dedent(src.split('ZipFile: |\n')[1].split('\n  Invoke:')[0]),ns)
  headers={'origin':'https://'+domain,'sec-fetch-site':'same-origin','sec-fetch-user':'?1','user-agent':'HeadlessChrome/999 SECRET','referer':'https://private.invalid/SECRET','content-type':'text/plain','x-gee-health':'1'}
  context={'domainName':domain,'http':{'method':'POST','protocol':'HTTP/2','sourceIp':'198.51.100.2'}}
  event={'rawPath':'/statistics/health','headers':headers,'requestContext':context}
  def send(body,extra={},**kw):
   db.reset_mock()
   with patch('builtins.print') as logs:
    res=ns['handler'](dict(event,body=body,headers=dict(headers,**extra),**kw),None)
   written=str(db.mock_calls)+str(logs.call_args_list)
   assert not any(x in written for x in ('SECRET','198.51','private.invalid','nickname','HeadlessChrome')),site
   return res['statusCode']
  def attributes():
   db.update_item.assert_called_once()
   call=db.update_item.call_args.kwargs
   assert call['TableName']=='daily' and set(call['Key'])=={'day'}
   return set(call['ExpressionAttributeNames'].values())-{'expires'}
  assert send('vr101xc')==204
  assert attributes()=={prefix+'speed_'+k for k in 'reports reload compact compactknown compactslow first firstslow dom load loadslow'.split()}
  assert send('vb0xx1w')==204
  assert attributes()=={prefix+'speed_'+k for k in 'reports wide history first paint paintslow'.split()}
  assert send('resource')==204 and attributes()=={prefix+'speed_resource'}
  for value in ('vr1111d','vn1111cc','x','vn10x1/','script\n'):
   assert send(value)==400
   db.update_item.assert_not_called()
  for blocked in [{'dnt':'1'},{'sec-gpc':'1'},{'origin':'https://private.invalid'}]:
   assert send('vn0010c',blocked)==403 and not db.update_item.called
  assert send('vn0010c',cookies=['private'])==403 and not db.update_item.called
  assert send('vn0010c',rawQueryString='private')==403 and not db.update_item.called
  db.update_item.side_effect=RuntimeError('SECRET')
  assert send('vn1111w')==204
  db.update_item.side_effect=None
  db.reset_mock()
  if site=='ProjectGee':ns['daily']('entry',False,{},event)
  else:ns['count'](event,'entry',int(time.time()),{})
  attrs=attributes() if site=="Founder" else {v for v in db.update_item.call_args.kwargs["UpdateExpression"].replace(","," ").split() if v.startswith(prefix)}
  assert {prefix+'traffic_'+k for k in 'src2 tool1 activation entrances marked_entrances'.split()}<=attrs
  assert not ns['aggregate_signals'](dict(event,headers={'dnt':'1'}),'entry',prefix)
  assert not ns['aggregate_signals'](dict(event,headers={'sec-gpc':'1'}),'entry',prefix)
  assert '760px' in ns['DIAGNOSTICS'] and 'geolocation' not in ns['DIAGNOSTICS']
 ns={}
 with patch('boto3.client',return_value=db):exec(dedent(regional.split('ZipFile: |\n')[2].split('\n  AdvocacyActivity:')[0]),ns)
 def record(age,**d):
  return {k:{'N':str(v)} for k,v in dict(day=day-age,expires=(day-age+30)*86400,**d).items()}
 db.batch_get_item.return_value={'Responses':{'daily':[record(0,gee_how=4,gee_speed_load=6,com_traffic_src1=7,area_bc=4),record(2,com_traffic_src1=12),record(16,com_traffic_src1=2),record(31,com_traffic_src1=99)]}}
 db.get_item.return_value={'Item':{'visits':{'N':'99'}}}
 report=ns['handler']({'report':'advocacy-v1'},None)
 assert [x[0][1] for x in report['trends']]==[7,19,21]
 assert report['groups'][-1][0] is None and report['how']==[4,4,4]
 assert len(report['trends'][0][1])==35 and report['trends'][0][1][28]==6
 assert report['visitors']==99
print('Trend checks passed for both sites')
