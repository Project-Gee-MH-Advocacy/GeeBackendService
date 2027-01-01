import io
import json
from pathlib import Path
import unittest
import router
import slots
import plan

def build(v):
    s = Path(__file__).parents[1].joinpath('ai/answer-template.json').read_text()
    return json.loads(s.replace('@REVISION@',v).replace('@WORKERS_SHA256@','a'*64))

A, B, C = [x*16 for x in 'abc']
artifacts = dict(CodeKey='gateway',WorkerKey='workers',CodeVersion='v1',WorkerVersion='v2')

class TestSlots(unittest.TestCase):
    def test_cycle_and_rollback(self):
        orig = build(A)
        t, args = slots.stage(orig,A,build(B),artifacts)
        self.assertFalse(args)
        for k,v in orig['Resources'].items():
            self.assertEqual(t['Resources'][k], v)
        self.assertEqual(t['Resources']['GreenFindAnswer']['Properties']['FunctionName'],'gee-find-answer-green')
        self.assertEqual(t['Resources']['GreenAnswer']['Properties']['Environment']['Variables']['GEE_SLOT'],'green')
        self.assertEqual(slots.route_vars(t).get('GREEN'),None)
        with self.assertRaises(ValueError):slots.enable(t,A,C)
        both = slots.enable(t,A,B)
        self.assertEqual(slots.active(both,A),'Blue')
        self.assertEqual(slots.active(both,B),'Green')
        with self.assertRaises(ValueError): slots.stage(both,B,build(C),artifacts)
        rollback = slots.drain(both,A)
        self.assertNotIn('GREEN',slots.route_vars(rollback))
        ready = slots.drain(both,B)
        self.assertNotIn('BLUE',slots.route_vars(ready))
        next_, args = slots.stage(ready,B,build(C),artifacts)
        self.assertEqual(args, artifacts)
        for k in slots.PARTS:
            self.assertEqual(next_['Resources']['Green'+k],both['Resources']['Green'+k])
        next_['Resources']['Router']['Properties']['Code'] = {'ZipFile':'old'}
        enabled = slots.enable(next_,B,C)
        self.assertEqual(slots.route_vars(enabled)['BLUE_CHAT'], C)
        self.assertEqual(slots.route_vars(enabled)['GREEN_CHAT'], B)
        self.assertEqual(enabled['Resources']['Router']['Properties']['Code']['ZipFile'],
                         Path(__file__).with_name('router.py').read_text())
        self.assertNotIn('GREEN_CHAT',slots.route_vars(slots.drain(enabled,C)))
        self.assertEqual(slots.active(enabled,C),'Blue')
        self.assertEqual(slots.active(enabled,B),'Green')
        self.assertEqual(slots.active(slots.drain(enabled,B),B),'Green')
        with self.assertRaises(ValueError):slots.drain(enabled,A)
    def test_forward_once(self):
        calls=[]
        def send(**kw):
            calls.append(kw)
            return dict(StatusCode=200,Payload=io.BytesIO(b'{"statusCode":200,"body":"{}"}'))
        event=dict(rawPath='/gee-answer',headers={'origin':'https://projectgee.com','x-gee-answer':A},
                   requestContext=dict(domainName='projectgee.com',http=dict(method='POST',sourceIp='ignored')),body='status')
        def run(e):return router.route(e,{A:'old',B:'new'},send)['statusCode']
        for revision,code in [(A,'status'),(B,'ask/0/337/words/0/sw')]:
            event['headers']['x-gee-answer']=revision
            event['body']=code
            self.assertEqual(run(event),200)
        self.assertEqual([x['FunctionName'] for x in calls],['old','new'])
        self.assertNotIn(b'ignored',calls[0]['Payload'])
        for changes in [{'rawPath':'/'},{'cookies':['x']},{'rawQueryString':'x'},{'isBase64Encoded':True}]:
            self.assertEqual(run(dict(event,**changes)),403)
        for k,v in [('x-gee-answer',C),('origin','https://example.org'),('referer','x'),('authorization','x'),('sec-fetch-site','cross-site')]:
            self.assertEqual(run(dict(event,headers={**event['headers'],k:v})),403)
        self.assertEqual(run(dict(event,body='private text')),400)
        self.assertEqual(len(calls),2)
        def fail(**kw):
            calls.append(kw)
            raise TimeoutError()
        self.assertIn('offline',router.route(event,{B:'new'},fail)['body'])
        self.assertEqual(len(calls),3)
    def test_chat_is_bounded_and_revision_specific(self):
        sent = []
        def send(**kwargs):
            sent.append(json.loads(kwargs['Payload']))
            return dict(StatusCode=200, Payload=io.BytesIO(b'{"statusCode":200,"body":"{}"}'))
        payload = dict(consent=True, message='Why?', history=[dict(user='Why is the sky blue?', assistant='Scattering.')])
        def run(text, rev=B):
            event = dict(rawPath='/gee-answer', body='chat/' + text,
                         headers={'origin':'https://projectgee.com','x-gee-answer':rev,'untrusted':'no'},
                         requestContext=dict(domainName='projectgee.com',http=dict(method='POST',sourceIp='no')))
            return router.route(event, {A:'old', B:'new'}, send, {B})['statusCode']
        good = json.dumps(payload)
        self.assertEqual(run(good, A), 400)
        for edit in [dict(consent=False),dict(consent=1),dict(message=' '),dict(message='a'*481),
                     dict(history=payload['history']*4),dict(history=[{'user':'a','assistant':'z'*721}]),
                     dict(history=[{'user':4,'assistant':'b'}]),dict(history='bad'),dict(extra=True)]:
            self.assertEqual(run(json.dumps(dict(payload,**edit))),400)
        for bad in ['plain text','[]',good+' '*16384,good.replace('{','{"consent":false,',1),'['*1500]:
            self.assertEqual(run(bad),400)
        self.assertFalse(sent)
        self.assertEqual(run(good),200)
        self.assertEqual(len(sent),1)
        self.assertEqual(sent[0]['body'],'chat/'+good)
        self.assertNotIn('untrusted',sent[0]['headers'])
        self.assertNotIn('sourceIp',sent[0]['requestContext']['http'])

    def test_deployed_plan(self):
        def page(v):
            return ('const catalog={"version":"'+v+'"}\n').encode()*2
        original=build(A)
        with self.assertRaises(ValueError):
            plan.observed(page(A)+page(B))
        staged, args, dest=plan.plan(original, page(A), 'stage', build(B), artifacts)
        self.assertEqual((args,dest),({},'GreenAnswer'))
        both, _, _=plan.plan(staged,page(A),'enable',verified=B)
        with self.assertRaises(ValueError):
            plan.plan(both,page(C),'drain')
        drained,_,dest=plan.plan(both,page(B),'drain')
        self.assertEqual(dest,'Answer')
        self.assertEqual(slots.active(drained,B),'Green')
        policy=json.loads(Path(__file__).with_name('protect.json').read_text())
        deny=policy['Statement'][1]
        self.assertEqual(deny['Action'],'Update:Delete')
        for name in deny['Resource']:
            self.assertIn(name.split('/')[1],both['Resources'])

    def test_reader(self):
        template=Path(__file__).parents[1].joinpath('Site.yml').read_text()
        self.assertIn("Path: !Sub '/project-gee/pages/${PageKey}/'",template)
        self.assertEqual(template.count('s3:GetObject'),1)
        self.assertIn(':${Website}/${PageKey}',template)

if __name__ == '__main__':unittest.main()
