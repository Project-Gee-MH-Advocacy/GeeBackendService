"""Run the actual inline Lambda with a stubbed origin."""
from pathlib import Path
from textwrap import dedent
from unittest.mock import patch
import unittest
source=(Path(__file__).resolve().parents[1]/'AWS/prod/Regional.yml').read_text()
code=dedent(source.split('ZipFile: |\n')[1].split('\n  Invoke:')[0])
class AnswerMetrics(unittest.TestCase):
    def test_counts_only(self):
        from unittest.mock import Mock
        stub=Mock()
        env={}
        with patch('boto3.client',return_value=stub):
            exec(dedent(source.split('  AnswerGateway:',1)[1].split('ZipFile: |\n')[1].split('\n  AnswerInvoke:')[0]),env)
        host='gabrielisntcrazy.com'
        headers={'origin':'https://'+host,'x-gee-metrics':'1','content-type':'text/plain;charset=UTF-8'}
        ctx=dict(domainName=host,http=dict(method='POST'))
        def send(body,**kw):
            event=dict(rawPath='/answer-metrics',headers=headers,requestContext=ctx,body=body)
            return env['handler'](dict(event,**kw),None)['statusCode']
        for invalid in ('','r2','a510','a420','a422','r1\n','a400x','a400\n','a4\u06600',None,{},'FictionalMarker42'):
            self.assertEqual(send(invalid),400)
        for invalid in [dict(rawQueryString='extra=1'),dict(isBase64Encoded=True),dict(cookies=['a=b']),dict(rawPath='/'),
                        dict(requestContext=dict(ctx,domainName='other.invalid'))]:
            self.assertIn(send('a400',**invalid),(400,403))
        for bad in [{'origin':'null'},{'x-gee-metrics':'bad'},{'cookie':'x'},
                    {'sec-fetch-site':'cross-site'},{'content-type':'application/json'}]:
            self.assertIn(send('a400',headers={**headers,**bad}),(400,403))
        stub.put_metric_data.assert_not_called()
        for domain in ('projectgee.com','www.projectgee.com','gabrielisntcrazy.com','www.gabrielisntcrazy.com'):
            # Fixed operating counters contain no device information, regardless of optional browser settings.
            self.assertEqual(send('a300',requestContext=dict(ctx,domainName=domain),
                headers={**headers,'origin':'https://'+domain,'sec-gpc':'1','dnt':'1'}),204)
            self.assertNotIn(domain,str(stub.put_metric_data.call_args))
            self.assertNotIn('sec-gpc',str(stub.put_metric_data.call_args))
        for token in ['a4006','a40000','b4','b0\n','b0text','b0?','r02','a4001 comment']:
            self.assertEqual(send(token),400)
        for mode,suite in [('1','LiveAnswers'),('check','LiveValidation')]:
            for token,expected in [('a400',[1,100,0,0,0,0]),('a2100',[1,50,1,1,0,1]),('a3011',[1,75,0,0,1,1]),
                                   ('a2112',[1,50,1,1,1,1]),('a4003',[1,100,0,0,0,0]),('a4004',[1,100,0,0,0,0]),
                                   ('a4005',[1,100,0,0,0,0]),('r1',[1,1,0]),('r0',[1,0,1]),
                                   ('b0',[1,1,0,0,0]),('b1',[1,0,1,0,0]),('b2',[1,0,0,1,0]),('b3',[1,0,0,0,1])]:
                self.assertEqual(send(token,headers={**headers,'x-gee-metrics':mode}),204)
                args=stub.put_metric_data.call_args.kwargs
                self.assertEqual(args['Namespace'],'ProjectGee/PROD')
                if token.startswith('a'):
                    names='Answers Confidence LowConfidence NoMatch SlowAnswer Friction AutoPass AutoWrongAnswer AutoUngraded AutoCheckError IntentMismatch WordingMismatch SourceMismatch HighConfidenceMismatch'.split()
                    c=int(token[4:5] or 0)
                    expected+=[int(v) for v in (c==1,c in (2,3,4),c in (0,5),c==5,c==2,c==3,c==4,c in (2,3,4) and token[1]=='4')]
                elif token.startswith('b'):
                    names='BugReports BugAnswer BugSource BugInterface BugOther'.split()
                else:
                    names='RatedAnswer CorrectAnswer WrongAnswer'.split()
                self.assertEqual({v['MetricName']:v['Value'] for v in args['MetricData']},dict(zip(names,expected)))
                for v in args['MetricData']:
                    self.assertEqual(v['StorageResolution'],1)
                    self.assertEqual(v['Timestamp']%10,0)
                    self.assertEqual(v['Dimensions'],[dict(Name='Service',Value='GeeGateway'),dict(Name='Suite',Value=suite)])
        for bad in ['a40017','a4001712','a400371','a4004721','a40047abc','a40007topic','a400171111111111111']:
            self.assertEqual(send(bad),400)
        for token,vals in [('a40017111',[3,0,0,0,0,0,0,3]),('a300471123456',[2,1,1,1,1,1,0,0]),('a300578',[0,0,0,0,0,0,1,0])]:
            self.assertEqual(send(token),204)
            data={v['MetricName']:v['Value'] for v in stub.put_metric_data.call_args.kwargs['MetricData']}
            self.assertEqual(data['ClaimAudits'],1)
            self.assertEqual([data[k] for k in ['ClaimsSupported','ClaimsContradicted','ClaimsUnsubstantiated',
              'ClaimsMissingCondition','ClaimsWrongNumber','ClaimsInvalidEvidence','ClaimAuditIncomplete','ClaimsPresented']],vals)
        stub.put_metric_data.side_effect=RuntimeError()
        self.assertEqual(send('a301'),503)

class PublicRoutes(unittest.TestCase):
    def check_support(self,body):
        self.assertEqual(body.count('class="crisis-help"'),1)
        support=body.split('<aside class="crisis-help"',1)[1].split('</aside>',1)[0]
        self.assertIn('<strong class="support-title">9-8-8 Suicide Crisis Helpline</strong>',support)
        self.assertEqual(support.count('<a '),2)
        for url in ('tel:988','sms:988'):
            self.assertEqual(body.count('href="'+url+'?oai_link_source=model_response_hotline"'),1)

    def enter(self,ns,event):
        response=ns['handler'](event,None)
        self.assertEqual(response['statusCode'],303)
        self.assertEqual(response['headers']['Location'],'/rights')
        cookie=response['cookies'][0]
        self.assertIn('Secure; HttpOnly; SameSite=Strict',cookie)
        item=ns['db'].put_item.call_args.kwargs['Item']
        self.assertEqual(set(item),{'pk','expires','waiver','host'})
        self.assertNotIn(cookie.split(';')[0].split('=')[1],str(item))
        ns['db'].get_item.return_value={'Item':item}
        return dict(rawPath='/rights',requestContext=dict(domainName='example.invalid',http=dict(method='GET')),
                    cookies=[cookie.split(';')[0]])

    def test_routes(self):
        with patch('boto3.client') as client,patch.dict('os.environ',BUCKET='test',GUESTS='guests'):
            ns={}
            exec(code,ns)
            get=client.return_value.get_object
            get.return_value={'Body':type('Stub',(),{'read':lambda self:b'page'})()}
            for method in ['GET','HEAD']:
                for path in ['/','/landing/','/admin','/login','/landing']:
                    event={'rawPath':path,'requestContext':{'http':{'method':method}}}
                    result=ns['handler'](event,None)
                    self.assertIn('Content-Security-Policy',result['headers'])
                    self.assertEqual(result['headers']['Referrer-Policy'],'same-origin')
                    if path in ['/','/landing/']:
                        route = '/' if path=='/' else '/{proxy+}'
                        self.assertIn("RouteKey: '"+method+" "+route+"'",source)
                        self.assertEqual(result['statusCode'],302)
                        self.assertEqual(result['headers']['Location'],'/landing')
                    elif path=='/landing':
                        self.assertEqual(result['statusCode'],200)
                        self.assertEqual(result['body'],'page' if method=='GET' else '')
                    else:
                        self.assertEqual(result['statusCode'],404)
            self.assertEqual(get.call_count,2)
    def test_reflection_separate(self):
        with patch('boto3.client') as client,patch.dict('os.environ',BUCKET='test',GUESTS='guests'):
            import io,sys
            sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS/prod'))
            from public import package
            site=package()
            for token in (b'/page-view',b'getCurrentPosition',b'geeSharedArea',b'/admin/activity',b'shareArea',b'audit-switch'):
                self.assertNotIn(token,site['index.html'])
            ns={}
            exec(code,ns)
            client.return_value.get_object.side_effect=lambda Bucket,Key:dict(Body=io.BytesIO(site[Key]))
            for path in ['/get-help','/get-help/']:
                for method in ['GET','HEAD']:
                    result=ns['handler'](dict(rawPath=path,requestContext=dict(http=dict(method=method))),None)
                    self.assertEqual(result['statusCode'],200)
                    if method=='HEAD':
                        self.assertEqual(result['body'],'')
                        continue
                    for value in ['Patient sign-in','action="/rights"','name="role" value="3"','name="nickname"','name="rights"','name="waiver"']:
                        self.assertIn(value,result['body'])
                    self.check_support(result['body'])
                    self.assertNotIn('Choose your role',result['body'])
                    self.assertNotIn('privateRoles',result['body'])
            for path in ['/landing','/reflection','/my-story']:
                body=ns['handler'](dict(rawPath=path,requestContext=dict(http=dict(method='GET'))),None)['body']
                self.check_support(body)
                self.assertEqual('The Things We Remember' in body,path=='/reflection')
                self.assertEqual(body.count('src="data:image/png;base64,'),2 if path=='/my-story' else 0)
                self.assertEqual('My First Night Home' in body,path=='/my-story')
                self.assertEqual(body.count('class="story-photo"'),4 if path=='/my-story' else 0)
                self.assertEqual('src="data:image/jpeg;base64,' in body,path=='/my-story')
                self.assertEqual('I will not stop until I regain' in body,path=='/my-story')
                self.assertEqual(body.count('href="/my-story"'),2 if path=='/landing' else 1)
                self.assertNotIn('rightsGuide',body)
                self.assertNotIn('law-example',body)
                self.assertEqual('<form' in body,path=='/landing')
                self.assertEqual('involuntary patient.' in body,path=='/reflection')

            event=dict(rawPath='/rights',requestContext=dict(domainName='example.invalid',http=dict(method='POST')),
                headers={'origin':'https://example.invalid','content-type':'application/x-www-form-urlencoded'},
                body='nickname=Test&rights=yes&role=3&waiver=2026-12-30.1')
            event=self.enter(ns,event)
            response=ns['handler'](event,None)
            page=response['body']
            self.check_support(page)
            for slug in ('why-gee','operating-contract','data-sources','privacy'):
                route='/rights/'+slug
                self.assertIn('href="'+route+'"',page)
                public=ns['handler'](dict(event,rawPath=route,cookies=[]),None)
                self.assertEqual(public['statusCode'],200)
                self.assertNotIn('cookies',public)
                self.assertNotIn('id=logout',public['body'])
                self.assertNotIn('class="rights-warning"',public['body'])
                self.assertNotIn('id="auth"',public['body'])
                self.assertNotIn('class="law-example"',public['body'])
                self.assertEqual(public['body'].count('<a data-source='),page.count('<a data-source=') if slug=='data-sources' else 0)
                self.assertEqual(ns['handler'](dict(event,cookies=[]),None)['statusCode'],303)
                detail=ns['handler'](dict(event,rawPath=route),None)
                self.assertEqual(detail['statusCode'],200)
                self.check_support(detail['body'])
                self.assertEqual('Jeff Bezos' in detail['body'],slug=='why-gee')
                self.assertIn('id=logout',detail['body'])
            self.assertEqual(page.count('class="law-example"'),10)
            # Why Gee links to the reflection by title. Its article must never appear in the guide.
            self.assertNotIn('The Things We Remember',page.split('<script nonce=',1)[0])
            self.assertNotIn('<article class="reflection"',page)
            self.assertNotIn('Perhaps that is how we leave a mark',page)
            self.assertIn('Your voice still matters',page)
            self.assertNotIn('six minutes',page)
            self.assertNotIn('id="auth"',page)
            self.assertIn('id=logout',page)
            nonce=page.split('<script nonce="')[1].split('"')[0]
            self.assertIn('nonce-'+nonce,response['headers']['Content-Security-Policy'])
            self.assertNotIn(nonce,ns['handler'](event,None)['body'])

    def test_founder_hosts(self):
        import io,sys,re
        sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS/prod'))
        from public import package
        site=package()
        with patch('boto3.client') as client,patch.dict('os.environ',BUCKET='test',GUESTS='guests'):
            ns={}
            exec(code,ns)
            client.return_value.get_object.side_effect=lambda Bucket,Key:dict(Body=io.BytesIO(site[Key]))
            hosts=('gabrielisntcrazy.com','www.gabrielisntcrazy.com')
            for host in hosts:
                def request(path,method='GET',**kwargs):
                    return ns['handler'](dict(rawPath=path,requestContext=dict(domainName=host,http=dict(method=method)),**kwargs),None)
                def check_page(result):
                    self.assertEqual(result['statusCode'],200)
                    page=result['body']
                    self.assertIn('<b>My Mission</b>',page)
                    self.assertNotIn('To help you understand your rights,',page)
                    self.assertIn('I will regain my liberty,',page)
                    # Only the fixed, user-initiated new-chat link may cross to the patient site.
                    handoff='<a href="https://projectgee.com/#gee" target="_blank" rel="noopener noreferrer">'
                    self.assertLessEqual(page.count(handoff),1)
                    self.assertNotRegex(page.replace(handoff,''),r'(?i)(?:https?:)?//(?:www\.)?(?:projectgee\.com|gabrielisntcrazy\.com)\b')
                    self.assertNotRegex(page,r'(?i)(?:href|src|action)=["\x27]//')
                    self.assertNotIn('type="password"',page)
                    return page
                for path in ('/','/landing/','/rights'):
                    self.assertEqual(request(path)['headers']['Location'],'/landing')
                for path in ('/landing','/get-help','/get-help/'):
                    result=request(path)
                    page=check_page(result)
                    self.assertNotIn('ENTRY_NONCE',page)
                    self.assertIn('function installGeePreview()',page)
                    self.assertIn('name="nickname" value="Guest"',page)
                    for nonce in re.findall(r'<script nonce="([^"]+)">', page):
                        self.assertIn('nonce-'+nonce,result['headers']['Content-Security-Policy'])
                    direct=path!='/landing'
                    if path=='/landing':
                        self.assertIn('<span>My Story. My Mission.</span>',page)
                        cards=page.split('<div class="roleGroups">',1)[1].split('</fieldset>',1)[0]
                        self.assertLess(page.index('<span>My Story. My Mission.</span>'),page.index(cards))
                        self.assertLess(page.index(cards),page.index('id="nickname"'))
                        self.assertEqual(re.findall(r'name="role" value="(\d)"',cards),['0','1','2','3'])
                        self.assertNotIn('disabled',cards)
                        self.assertIn('name="role" value="3" checked',cards)
                        self.assertIn('Private account sign-in is not available yet.',page)
                        self.assertNotIn('type="password"',page)
                    self.assertEqual('Choose your role' in page,not direct)
                    self.assertEqual('privateRoles' in page,not direct)
                    self.assertEqual(page.count('name="role"'),1 if direct else 4)
                    for field in ('nickname','waiver','rights'):
                        self.assertIn('name="'+field+'"',page)
                    self.assertIn('action="/rights"',page)
                    if not direct:self.assertEqual(page.split('</head>',1)[1].count('href="/rights/'),4)
                for path in ('/my-story','/reflection',*ns['public_pages']):
                    page=check_page(request(path))
                    self.assertNotIn('name="nickname"',page)
                for path in ('/admin','/login','/documents'):
                    self.assertEqual(request(path)['statusCode'],404)
                headers={'origin':'https://'+host,'content-type':'application/x-www-form-urlencoded'}
                body='nickname=Example&rights=yes&role=3&waiver=2026-12-30.1'
                wrong='projectgee.com'
                self.assertEqual(request('/rights','POST',headers=dict(headers,origin='https://'+wrong),body=body)['statusCode'],403)
                bad=request('/rights','POST',headers=headers,body=body.replace('role=3','role=1'))
                self.assertEqual(bad['headers']['Location'],'/landing?entry=retry')
                accepted=request('/rights','POST',headers=headers,body=body)
                self.assertEqual(accepted['headers']['Location'],'/rights')
                self.assertNotIn('Domain=',accepted['cookies'][0])
                cookie=[accepted['cookies'][0].split(';')[0]]
                item=ns['db'].put_item.call_args.kwargs['Item']
                self.assertEqual(item['host']['S'],host)
                ns['db'].get_item.return_value={'Item':item}
                for path in ('/landing','/rights'):
                    guide=check_page(request(path,cookies=cookie))
                    self.assertLess(guide.index('class="guide-about"'),guide.index('class="gee-launch"'))
                    self.assertLess(guide.index('class="gee-launch"'),guide.index('class="chapter"'))
                    self.assertNotIn('name="nickname"',guide)
                item['host']['S']=wrong
                self.assertEqual(request('/rights',cookies=cookie)['headers']['Location'],'/landing')

    def test_activity(self):
        import io,sys
        sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS/prod'))
        from public import package
        site=package()
        with patch('boto3.client') as client,patch.dict('os.environ',BUCKET='test',GUESTS='guests',COUNTS='totals'):
            ns={}
            exec(code,ns)
            client.return_value.get_object.side_effect=lambda Bucket,Key:dict(Body=io.BytesIO(site[Key]))
            write=ns['totals'].update_item
            def request(path,method='GET',body='',cookies=[],extra={}):
                headers={'user-agent':'Mozilla Android Chrome/998.1 Mobile','accept-language':'fr-CA',
                         'origin':'https://'+host,'content-type':'application/x-www-form-urlencoded',**extra}
                return ns['handler'](dict(rawPath=path,queryStringParameters={'q':'private'},headers=headers,
                    requestContext=dict(domainName=host,http=dict(method=method,sourceIp='2001:db8::c')),
                    body=body,cookies=cookies),None)
            def metrics():
                args=write.call_args.kwargs
                self.assertEqual(args['TableName'],'totals')
                self.assertEqual(set(args['Key']),{'day'})
                day=int(args['Key']['day']['N'])
                self.assertEqual(int(args['ExpressionAttributeValues'][':expires']['N']),(day+30)*86400)
                self.assertNotRegex(str(args),r'2001:|998|private|nickname|cookie|fr-CA|/rights')
                return set(args['ExpressionAttributeNames'].values())-{'expires'}
            for host in ('gabrielisntcrazy.com','www.gabrielisntcrazy.com'):
                tag='com_'
                write.reset_mock()
                request('/rights')
                request('/')
                request('/landing','HEAD')
                request('/admin')
                request('/style.css')
                request('/landing',extra={'sec-purpose':'prefetch'})
                write.assert_not_called()
                for path,key in ns['routes'].items():
                    if key=='guide':continue
                    n=write.call_count
                    result=request(path)
                    self.assertEqual(result['statusCode'],200,path)
                    self.assertNotIn('cookies',result)
                    self.assertEqual(write.call_count,n+1)
                    self.assertEqual(metrics(),{tag+key})
                    self.assertIn('<link rel="privacy-policy" href="/rights/privacy">',result['body'],path)
                    footer=result['body'].split('<footer>',1)[1].split('</footer>',1)[0]
                    self.assertNotIn('/rights/privacy',footer,path)
                    self.assertIn('BC | We do not accept donations.',footer,path)
                    self.assertIn('e.persisted',result['body'])
                    self.assertIn("credentials:'omit'",result['body'])
                    if key=='privacy':
                        self.assertIn('Optional statistics are off.',result['body'])
                        self.assertIn('id="statistics"',result['body'])
                        self.assertNotIn('navigator.geolocation',result['body'])
                def choice(body,**kw):return request('/rights/privacy','POST',body,**kw)
                yes='mode=on&area=bc&adult=yes'
                self.assertEqual(choice(yes,extra={'origin':'https://elsewhere.invalid'})['statusCode'],403)
                for bad in ('mode=on&area=bc','mode=on&area=12.2&adult=yes',yes+'&area=other',yes+'&a=x',yes*20):
                    self.assertEqual(choice(bad)['statusCode'],400)
                result=choice(yes)
                self.assertEqual(result['statusCode'],303)
                cookie=result['cookies'][0]
                self.assertEqual(cookie,'__Host-gee-counts=v1-bc; Path=/; Max-Age=3600; Secure; HttpOnly; SameSite=Strict')
                cookies=[cookie.split(';')[0]]
                request('/landing',cookies=cookies)
                self.assertEqual(metrics(),{tag+'entry','shared','area_bc','browser_chrome','os_android','device_mobile','language_fr','ipv6'})
                request('/landing',cookies=['__Host-gee-counts=v1-none'])
                self.assertNotIn('area_bc',metrics())
                for signal in ('dnt','sec-gpc'):
                    request('/landing',cookies=cookies,extra={signal:'1'})
                    self.assertEqual(metrics(),{tag+'entry'})
                    self.assertEqual(choice(yes,extra={signal:'1'})['statusCode'],400)
                self.assertIn('Max-Age=0',choice('mode=off')['cookies'][0])
                token=request('/rights','POST','nickname=Example&rights=yes&role=3&waiver=2026-12-30.1')['cookies'][0]
                self.assertEqual(metrics(),{tag+'entries'})
                ns['db'].get_item.return_value={'Item':ns['db'].put_item.call_args.kwargs['Item']}
                auth=[token.split(';')[0]]
                request('/landing',cookies=auth)
                self.assertEqual(metrics(),{tag+'guide'})
                out=request('/rights','POST','action=logout',auth+cookies)
                self.assertTrue(all('Max-Age=0' in v for v in out['cookies']))
                self.assertEqual(len(out['cookies']),2)
                self.assertEqual(request('/statistics/restore','POST','page=story',cookies)['statusCode'],204)
                self.assertEqual(metrics(),{tag+'story',tag+'restores'})
                n=write.call_count
                self.assertEqual(request('/statistics/restore','POST','page=unknown')['statusCode'],400)
                self.assertEqual(request('/statistics/restore','POST','page=story&name=extra')['statusCode'],400)
                self.assertEqual(write.call_count,n)
            write.side_effect=RuntimeError('redacted')
            with patch('builtins.print') as log:
                self.assertEqual(request('/landing')['statusCode'],200)
                log.assert_any_call('Public aggregate unavailable')
                self.assertIn('DailyFailures',str(log.call_args))

    def test_private_totals(self):
        import time
        widget=dedent(source.split('ZipFile: |\n')[2].split('\n  AdvocacyActivity:')[0])
        day=int(time.time())//86400
        def item(**values):return {k:{'N':str(v)} for k,v in values.items()}
        with patch('boto3.client') as client,patch.dict('os.environ',COUNTS='totals'):
            ns={}
            exec(widget,ns)
            query=client.return_value.batch_get_item
            query.return_value={'Responses':{'totals':[item(day=day,expires=(day+30)*86400,com_guide=8,area_bc=4,ipv6=5),
                item(day=day-2,expires=0,gee_entry=55,area_bc=8)]}}
            html=ns['handler']({},None)
            self.assertIn('IPv6 5',html)
            self.assertNotIn('British Columbia',html)
            self.assertNotIn('>55<',html)
            self.assertIn('>8<',html)
            self.assertEqual(len(query.call_args.kwargs['RequestItems']['totals']['Keys']),30)

    def test_visitor_count(self):
        import io,sys,os
        sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS/prod'))
        from public import package
        site=package()
        with patch('boto3.client') as client,patch.dict(os.environ,BUCKET='test',GUESTS='guests',COUNTS='totals',VISITORS='visitors'):
            ns={}
            exec(code,ns)
            db=client.return_value
            db.get_object.side_effect=lambda Bucket,Key:dict(Body=io.BytesIO(site[Key]))
            n=0
            def increment(**kw):
                nonlocal n
                if kw['TableName']=='visitors':
                    self.assertEqual(kw['ExpressionAttributeValues'],{':one':{'N':'1'}})
                    self.assertEqual(kw['ReturnValues'],'UPDATED_NEW')
                    n+=1
                    return {'Attributes':{'visits':{'N':str(n)}}}
            db.update_item.side_effect=increment
            db.get_item.side_effect=lambda **kw:{'Item':{'visits':{'N':str(n)}}}
            for host in ('gabrielisntcrazy.com','www.gabrielisntcrazy.com'):
                def req(path,method='GET',**kwargs):
                    return ns['handler'](dict(rawPath=path,requestContext=dict(domainName=host,http=dict(method=method)),**kwargs),None)
                old=n
                writes=db.update_item.call_count
                for _ in range(3):
                    check=req('/visitor-count')
                    self.assertEqual(check['statusCode'],200)
                    self.assertEqual(check['headers']['Cache-Control'],'no-store')
                    self.assertEqual(check['body'],str(n))
                    self.assertNotIn('cookies',check)
                    self.assertTrue(db.get_item.call_args.kwargs['ConsistentRead'])
                self.assertEqual(db.update_item.call_count,writes)
                self.assertIn('setInterval(()=>sync(),5000)',req('/my-story')['body'])
                for path in ('/','/landing/','/rights','/style.css','/Project-G.svg','/login','/admin'):
                    req(path)
                req('/get-help','HEAD')
                req('/landing',headers={'sec-purpose':'prefetch'})
                self.assertEqual(old,n)
                for path in ('/landing','/landing','/get-help','/get-help/','/reflection','/my-story',*ns['public_pages']):
                    old+=int(path in ('/landing','/get-help','/get-help/'))
                    data=req(path)['body']
                    self.assertEqual(old,n)
                    self.assertEqual(data.count('id="visitorCount"'),1)
                    self.assertIn('Project Gee 2026<span class="visitor-total"',data.split('<footer>')[1])
                    self.assertIn('Visitor Count: <b id="visitorCount">'+str(n)+'</b>',data.split('<footer>')[1])
                h={'origin':'https://'+host,'content-type':'application/x-www-form-urlencoded'}
                for kind in ('entry','help','guide'):
                    old+=int(kind!='guide')
                    res=req('/statistics/restore','POST',headers=h,body='page='+kind)
                    self.assertEqual(res['body'],str(old))
                    self.assertEqual(n,old)
            db.update_item.side_effect=RuntimeError('redacted')
            with patch('builtins.print'):
                self.assertEqual(req('/landing')['statusCode'],200)
            widget=dedent(source.split('ZipFile: |\n')[2].split('\n  AdvocacyActivity:')[0])
            report={}
            exec(widget,report)
            import time
            day=int(time.time())//86400
            db.batch_get_item.return_value={'Responses':{'totals':[{k:{'N':str(v)} for k,v in
                dict(day=day,expires=(day+30)*86400,com_entry=9,gee_entry=4,gee_restores=2,area_other=4,area_bc=5,com_entries=3).items()}]}}
            result=report['handler']({'report':'advocacy-v1'},None)
            self.assertEqual(result['visitors'],n)
            self.assertEqual(result['groups'][-1],[5,None,None])
            self.assertEqual([p['loads'] for p in result['periods']],[13,13,13])
            self.assertEqual(result['periods'][0]['pages'][:2],[[9,4],[0,0]])
            self.assertEqual(result['periods'][0]['restores'],2)
            self.assertEqual(result['periods'][0]['guests'],3)

    def test_guest(self):
        with patch('boto3.client') as client,patch.dict('os.environ',BUCKET='test',GUESTS='guests'):
            ns={}
            exec(code,ns)
            get=client.return_value.get_object
            get.return_value={'Body':type('Stub',(),{'read':lambda self:b'<!--entry-->form<!--end-entry-->'})()}
            domain='example.invalid'
            body='nickname=%3Cb%3E&rights=yes&role=3&waiver=2026-12-30.1'
            event=dict(rawPath='/rights',requestContext=dict(domainName=domain,http=dict(method='POST')),
                headers={'origin':'https://'+domain,'content-type':'application/x-www-form-urlencoded'})
            for bad in ('',body.replace('yes','no'),body.replace('role=3','role=0'),body.split('&waiver')[0],body+'&role=3',body.replace('%3Cb%3E','+')):
                rejected=ns['handler'](dict(event,body=bad),None)
                self.assertEqual(rejected['statusCode'],303)
                self.assertEqual(rejected['headers']['Location'],'/landing?entry=retry')
                ns['db'].put_item.assert_not_called()
            self.assertEqual(ns['handler'](dict(event,body=body,headers={}),None)['statusCode'],403)
            get.assert_not_called()
            read=self.enter(ns,dict(event,body=body))
            for _ in range(3):
                response=ns['handler'](read,None)
                self.assertEqual(response['statusCode'],200)
                self.assertNotIn('form',response['body'])
            ns['db'].put_item.assert_called_once()
            resume=ns['handler'](dict(read,rawPath='/get-help'),None)
            self.assertEqual(resume['statusCode'],302)
            self.assertEqual(resume['headers']['Location'],'/rights')
            self.assertNotIn('cookies',resume)
            home=ns['handler'](dict(read,rawPath='/landing'),None)
            self.assertEqual(home['statusCode'],200)
            self.assertEqual(home['body'],response['body'])
            self.assertNotIn('id="resume"',home['body'])
            self.assertNotIn('name="nickname"',home['body'])
            self.assertEqual(ns['handler'](dict(read,cookies=[]),None)['headers']['Location'],'/landing')
            with patch('time.time',return_value=9999999999):
                self.assertEqual(ns['handler'](read,None)['headers']['Location'],'/landing')
            logout=ns['handler'](dict(event,body='action=logout',cookies=read['cookies']),None)
            self.assertEqual(logout['statusCode'],303)
            self.assertIn('Max-Age=0',logout['cookies'][0])
            ns['db'].delete_item.assert_called_once()
            ns['db'].get_item.return_value={}
            self.assertEqual(ns['handler'](read,None)['headers']['Location'],'/landing')
if __name__=='__main__':unittest.main()
