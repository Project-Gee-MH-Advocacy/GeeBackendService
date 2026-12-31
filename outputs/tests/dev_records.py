"""Opt-in end-to-end test on newly created synthetic jobs only."""
import json,time,sys,secrets
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS/dev'))
from casework import Desk
from pipeline import FIXTURES,SCOPES
from botocore.exceptions import ClientError

def denied(fn):
    try:fn()
    except PermissionError:return
    raise AssertionError('request should have been denied')

def test():
    d=Desk('suite-'+secrets.token_hex(8))
    jobs={}
    for sha,name in FIXTURES.items():jobs[name]=d.intake(sha)
    for _ in range(95):
        states=[d.poll(job)['status'] for job in jobs.values()]
        print(states,flush=True)
        if set(states)=={'REVIEW'}:break
        time.sleep(4)
    assert set(states)=={'REVIEW'}
    exercise(d,jobs)

def exercise(d,jobs):
    assert not d.hydrate()['records']
    for name,job in jobs.items():
        r=d.get(job)
        assert 'timeline' not in r and not r.get('pageUIDs')
        output=d.output(r)
        assert not output['pageUIDs']
        member='Friend or Family Member'
        denied(lambda:d.inline(job,0,member))
        assert d.inline(job,0,'admin')
        if name=='signal.mp3':
            d.decide(job,'reject')
            denied(lambda:d.inline(job,0,'admin'))
            continue
        if name=='dialogue.mp4':
            assert len({t['speaker'] for t in output['turns']})>=2
            assert all(t['end']>=t['start']>=0 for t in output['turns'])
        d.decide(job,'defer')
        record=dict(title='Synthetic fixture',seq=0,matters=['Medical','Divorce'],category='Legal Document',
            created='2026-12-30',event='',reporter={'key':'00000000'},description='A fictional test.',
            people=[dict(key='10000000',kind='Friend',name='Alex',icon='U')],roles=[member],
            approval=dict(job=job,comment='Synthetic approval'),file=dict(name=name,fixture=r['sha']))
        if output['turns']:record['speakers']={output['turns'][0]['speaker']:'10000000'}
        denied(lambda:d.save({**record,'roles':['Medical Treatment Provider']},'Admin',job))
        asset=d.save(record,'Admin',job)
        denied(lambda:d.save(record,'Admin',job))
        id=asset['id']
        assert len(id)==8 and len(set(asset['pageUIDs']))==len(asset['pageUIDs'])>0
        assert d.get(id)['timeline']=='approved'
        assert d.inline(id,0,member)
        denied(lambda:d.inline(id,0,'Medical Treatment Provider'))
        original=asset['pageUIDs']
        asset.update(seq=1,title='Updated',roles=['Retained Legal Counsel'],category='Medical Record')
        asset=d.save(asset,'Admin')
        assert asset['pageUIDs']!=original
        denied(lambda:d.inline(id,1,member))
        denied(lambda:d.inline(id,0,'admin'))
        asset['deleted']=asset.pop('file')
        asset['seq']=2
        asset=d.save(asset,'Admin')
        assert 'timeline' not in d.get(id)
        denied(lambda:d.inline(id,2,'admin'))
        asset['file']=asset.pop('deleted')
        asset['seq']=3
        asset=d.save(asset,'Admin')
        assert d.inline(id,3,'Retained Legal Counsel')
        print(name,'review, approval, scopes, revision, delete and restore passed',flush=True)
    restored=d.hydrate()
    assert not restored['jobs'] and len(restored['records'])==24
    print('Restored all 24 record revisions')
if __name__=='__main__':test()
