"""Run only the seven pinned fictional inputs. Stop at review without approving."""
from pathlib import Path
import boto3,os,time,json,sys
from pipeline import Store, FIXTURES,require,TYPES
def configure():
    boto3.setup_default_session(profile_name='project-g-dev',region_name='ca-central-1')
    require(boto3.client('sts').get_caller_identity()['Account']=='436001847949')
    stack=boto3.client('cloudformation').describe_stacks(StackName='project-g-synthetic-dev')['Stacks'][0]
    require(stack['StackStatus']=='UPDATE_COMPLETE')
    out={r['OutputKey']:r['OutputValue'] for r in stack['Outputs']}
    require(out['Bucket']=='project-g-synthetic-dev-436001847949-ca-central-1')
    os.environ.update(BUCKET=out['Bucket'],TABLE=out['Records'],KEY=out['ObjectsKey'])
    for kind in TYPES:os.environ[kind.upper()+'_QUEUE']=out[kind.title()+'Queue']
    return Store()

if __name__=='__main__':
    store=configure()
    dest=Path(sys.argv[1])
    if dest.exists(): jobs=json.loads(dest.read_text())
    else:
        jobs={}
        for sha,name in FIXTURES.items():
            root=Path(__file__).resolve().parents[2]/'tests'
            path=root/name if name.endswith('pdf') else root/'fictional'/name
            r=store.intake(path.read_bytes(),'Contemporaneous Evidence',['Medical'],'SELF','A fictional training sample for pipeline verification.','2026-12-30')
            jobs[name]=r['id']
            dest.write_text(json.dumps(jobs))
    last={}
    for attempt in range(80):
        for name,id in jobs.items():
            r=store.get(id)
            require('timeline' not in r and r['draft'])
            if r['status']=='SCAN':
                try:store.route(id,r['version'])
                except PermissionError:pass
            if last.get(name)!=r['status']:print(name,r['status'],flush=True)
            last[name]=r['status']
        if set(last.values())=={'REVIEW'}: break
        time.sleep(5)
    require(len(jobs)==len(FIXTURES) and set(last.values())=={'REVIEW'})
    print('All jobs held for owner review. No records published.')
