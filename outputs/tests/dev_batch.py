"""Opt-in 100-job AWS DEV exercise. Only pinned synthetic fixtures, isolated desk."""
from collections import Counter
from pathlib import Path
import secrets,sys,time
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS/dev'))
from casework import Desk
from pipeline import FIXTURES,require

def run():
    desk=Desk('batch-'+secrets.token_hex(10))
    print('Workspace',desk.name,flush=True)
    names={name:sha for sha,name in FIXTURES.items()}
    files={'note.txt':'text','desk.png':'image','signal.wav':'audio','pattern.mp4':'video'}
    jobs={}
    for name in list(files)*25:
        jobs[desk.intake(names[name])]=files[name]
    require(len(jobs)==100)
    waiting=set(jobs)
    deadline=time.monotonic()+900
    while waiting and time.monotonic()<deadline:
        for job in list(waiting):
            state=desk.poll(job)
            require(state['status'] in ('SCAN','QUEUED','TRANSCRIBING','REVIEW'))
            if state['status']=='REVIEW':
                r=desk.get(job)
                require(r['draft'] and 'timeline' not in r and not r['grants'])
                require(state['output']['kind']==jobs[job] and not state['output']['pageUIDs'])
                waiting.remove(job)
        print('Reviewed outputs ready',100-len(waiting),flush=True)
        if waiting:time.sleep(5)
    require(not waiting)
    snapshot=desk.hydrate()
    require(len(snapshot['jobs'])==100 and not snapshot['records'])
    for role in ('Friend or Family Member','Medical Treatment Provider','Retained Legal Counsel'):
        require(not desk.index(role))
    print('Passed 100 isolated drafts, zero indexed',dict(Counter(jobs.values())))
if __name__=='__main__':run()
