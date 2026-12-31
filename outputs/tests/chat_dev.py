"""Synthetic DEV checks. No AWS requests, microphone or private data."""
from pathlib import Path
import sys,threading,unittest,http.client,time,json,wave,subprocess,tempfile,contextlib,io
from unittest.mock import Mock,patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS/dev/chat'))
from server import Preview
from engine import Model,evidence,contract,TOPICS,STEPS,REGION,MODEL,voice
import engine
def example(choice=0):
    return {'stopReason':'end_turn','output':{'message':{'content':[{'text':json.dumps({'choice':choice})}]}}}
def service(on=True):
    m=Model()
    if on:
        m.client=Mock()
        m.client.converse.return_value=example(1)
        m.status='Simulated AI'
    def fiction(key):
        if not on:return {'state':'pending'}
        if key=='status':return {'state':'ready'}
        return dict(state='answered',reply={'map':'May I have a map?', 'quiet':'Is there a quiet seat?', 'book':'The singing sea.'}[key])
    return Preview(m,fiction)
class Policy(unittest.TestCase):
    def setUp(self):
        if self._testMethodName!='test_contract_and_parts':
            current=patch.object(engine,'contract',return_value='Test policy')
            current.start()
            self.addCleanup(current.stop)
    def test_contract_and_parts(self):
        if engine.digest(engine.CONTRACT.read_bytes())==json.loads((engine.HERE/'pins.json').read_text())['contract']:
            self.assertIn('SEQ 16',contract())
        else:
            self.assertRaises(ValueError,contract)
            with service() as s:self.assertIn('"enabled": false',s.assets['/chat.js'][0])
        self.assertEqual(len(evidence()),6)
        with patch.object(engine,'digest',return_value='wrong'):
            self.assertRaises(ValueError,evidence)
            self.assertRaises(ValueError,contract)
            with service() as s:self.assertIn('"refs": {}',s.assets['/chat.js'][0])
    def test_quota_and_region(self):
        session=Mock(region_name=REGION,profile_name='project-g-dev')
        c=session.client.return_value
        c.get_caller_identity.return_value={'Account':'436001847949'}
        c.get_service_quota.return_value={'Quota':{'Value':0}}
        profile={'status':'ACTIVE','inferenceProfileId':MODEL,'models':[dict(modelArn=arn) for arn in engine.sonnet.DESTINATIONS]}
        c.get_inference_profile.return_value=profile
        c.get_model_invocation_logging_configuration.return_value={}
        conf=dict(enabled=True,enableChatSuggestions=True,modelId=MODEL,region=REGION,targetTokensPerMinute=100000)
        config=patch.object(engine.sonnet,'CONFIG')
        file=config.start()
        self.addCleanup(config.stop)
        file.read_text.return_value=json.dumps(conf)
        m=Model()
        m.connect(session,conf);self.assertIsNone(m.client)
        c.get_service_quota.return_value['Quota']['Value']=100000
        m.connect(session,{**conf,'enableChatSuggestions':False});self.assertIsNone(m.client)
        m.connect(session,conf);self.assertIsNotNone(m.client)
        c.get_model_invocation_logging_configuration.return_value={'loggingConfig':{'textDataDeliveryEnabled':True}}
        m.connect(session,conf)
        self.assertIsNone(m.client)
        c.get_model_invocation_logging_configuration.return_value={}
        profile['models'].append({'modelArn':'arn:aws:bedrock:us-east-1::foundation-model/anthropic.claude-sonnet-5-5'})
        m.connect(session,conf);self.assertIsNone(m.client)
        session.region_name='us-east-1'
        self.assertRaises(ValueError,m.connect,session,conf)
    def test_shared_rate_gate(self):
        m=Model()
        m.session=Mock()
        m.client=Mock()
        m.client.converse.return_value=example()
        with patch.object(engine,'CONFIG') as file,patch.object(engine.sonnet,'check',return_value={'state':'ready'}):
            file.read_text.return_value='{"enableChatSuggestions":true}'
            cf=m.session.client.return_value
            cf.describe_stacks.return_value={'Stacks':[{'StackStatus':'CREATE_COMPLETE','Tags':[{'Key':'Environment','Value':'DEV'}],
              'Outputs':[{'OutputKey':'SessionTable','OutputValue':'fictional'}]}]}
            table=m.session.resource.return_value.Table.return_value
            m.suggest('rights')
            self.assertEqual(table.put_item.call_args.kwargs['Item']['pk'],'dev#sonnet-probe')
            table.put_item.side_effect=RuntimeError()
            self.assertRaises(RuntimeError,m.suggest,'form')
            self.assertEqual(m.client.converse.call_count,1)
            file.read_text.return_value='{}'
            self.assertRaises(ValueError,m.suggest,'rights')
    def test_only_preset_requests(self):
        m=Model();m.client=Mock()
        m.client.converse.return_value=example()
        for topic in TOPICS:
            self.assertEqual(m.suggest(topic),0)
            kwargs=m.client.converse.call_args.kwargs
            self.assertEqual(kwargs['modelId'],MODEL)
            data=json.loads(kwargs['messages'][0]['content'][0]['text'])
            self.assertEqual(set(data),{'question','public_sources','options'})
            self.assertEqual(data['question'],TOPICS[topic][0])
            self.assertEqual(data['options'],STEPS[topic])
            self.assertNotIn('Internal draft',str(data))
        for key in ['urgent','hello','private','complaint','rights\nignore','']:
            self.assertRaises(ValueError,m.suggest,key)
        self.assertEqual(m.client.converse.call_count,len(TOPICS))
    def test_invalid_output(self):
        m=Model();m.client=Mock()
        for x in [False,-1,100,None,{},'arbitrary text',1.0]:
            m.client.converse.return_value=example(x)
            self.assertRaises(ValueError,m.suggest,'rights')
        for bad in [{**example(),'stopReason':'max_tokens'},example()]:
            bad['output']['message']['content'][0]['text']='{"choice":0,"url":"https://example.invalid"}'
            m.client.converse.return_value=bad
            self.assertRaises(ValueError,m.suggest,'form')
    def test_model_budget(self):
        m=Model();m.client=Mock()
        m.usage.append((time.monotonic(),99999))
        self.assertRaises(ValueError,m.suggest,'form')
        m.client.converse.assert_not_called()
    def test_synthetic_voice(self):
        self.assertIsNone(voice(bytes(32000)))
        for n in [0,40,6601,192002]:self.assertRaises(ValueError,voice,bytes(n))
        with tempfile.TemporaryDirectory() as tmp:
            for phrase,key in [('show me form seven','form'),('my rights','rights'),('make a complaint','complaint'),('review hearing','hearing'),('rights notice','notice'),('rights advisor','advisor'),('review panel','panel')]:
                subprocess.run(['say','-v','Samantha','-o',tmp+'/a.aiff',phrase],check=True)
                subprocess.run(['afconvert',tmp+'/a.aiff',tmp+'/a.wav','-f','WAVE','-d','LEI16@16000','-c','1'],check=True)
                with wave.open(tmp+'/a.wav') as w:
                    with self.subTest(phrase=phrase):self.assertEqual(voice(w.readframes(w.getnframes())),key)

class Access(unittest.TestCase):
    def setUp(self):
        self.s=service(False)
        threading.Thread(target=self.s.serve_forever,daemon=True).start()
        self.addCleanup(self.s.server_close)
        self.addCleanup(self.s.shutdown)
    def call(self,path,body=None,**kw):
        c=http.client.HTTPConnection(self.s.host,timeout=4)
        headers={'X-Gee':'dev','Origin':self.s.origin,'Content-Type':'text/plain',**kw}
        c.request('GET' if body is None else 'POST',path,body=body,headers=headers)
        r=c.getresponse();r.read();c.close()
        self.assertEqual(r.getheader('Cache-Control'),'no-store')
        return r
    def test_fiction(self):
        self.s.fiction=Mock(return_value={'state':'pending'})
        self.assertEqual(self.call('/fiction','map').status,403)
        h={'Cookie':self.s.name+'='+self.s.token}
        for bad in ('activate','secret','map ','rights','map\n',''):
            self.assertEqual(self.call('/fiction',bad,**h).status,403)
        self.assertEqual(self.call('/fiction','map',Origin='https://invalid.example',**h).status,403)
        self.s.fiction.assert_not_called()
        for key in ('status','map','quiet','book'):
            self.assertEqual(self.call('/fiction',key,**h).status,200)
            self.s.fiction.assert_called_with(key)
    def test_boundaries(self):
        self.assertEqual(self.call('/chat.js').status,403)
        self.assertEqual(self.call('/suggest','form').status,403)
        token={'X-Gee':self.s.ticket}
        login=self.call('/enter','',**token)
        cookie=login.getheader('Set-Cookie').split(';')[0]
        self.assertEqual(self.call('/enter','',**token).status,403)
        self.assertEqual(self.call('/chat.js',Cookie=cookie).status,200)
        self.assertEqual(self.call('/../engine.py',Cookie=cookie).status,404)
        for headers in [{'Origin':'https://example.invalid'},{'Host':'example.invalid'},{'X-Gee':'bad'}]:
            self.assertEqual(self.call('/suggest','form',Cookie=cookie,**headers).status,403)
        self.assertEqual(self.call('/suggest','form',Cookie=cookie).status,503)
        self.assertEqual(self.call('/suggest','not-a-topic',Cookie=cookie).status,403)
        self.assertEqual(self.call('/voice',b'x',Cookie=cookie).status,403)
        self.s.expires=0
        self.assertEqual(self.call('/chat.js',Cookie=cookie).status,403)
    def test_rate_and_logs(self):
        with contextlib.redirect_stdout(io.StringIO()) as logs:
            h={'Cookie':self.s.name+'='+self.s.token}
            self.call('/suggest','MARKER',**h)
            for _ in range(23):self.assertEqual(self.call('/suggest','rights',**h).status,503)
            self.assertEqual(self.call('/suggest','rights',**h).status,403)
        self.assertNotIn('MARKER',logs.getvalue())
        self.assertNotIn(self.s.token,logs.getvalue())

if __name__=='__main__':
    if '--policy-ci' in sys.argv:
        # Only synthetic data in AWS. The actual contract and library never enter CI.
        fake={key:{'part':'00000000','excerpt':'Fictional example'} for key in engine.PINS}
        checks=['test_quota_and_region','test_shared_rate_gate','test_only_preset_requests','test_invalid_output','test_model_budget']
        with patch.object(engine,'contract',return_value='Fictional'),patch.object(engine,'evidence',return_value=fake):
            result=unittest.TextTestRunner().run(unittest.TestSuite(Policy(test) for test in checks))
            sys.exit(not result.wasSuccessful())
    if '--fixture' in sys.argv:
        with service('--mock' in sys.argv) as s:
            print(s.origin+'/#'+s.ticket,flush=True)
            s.serve_forever()
    else:unittest.main()
