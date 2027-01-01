"""Construct reviewed CloudFormation deltas for a two-slot answer service."""
import copy
import json
from pathlib import Path
import re

PARTS = ('FindAnswerRole', 'FindAnswer', 'FactCheckRole', 'FactCheck', 'Role', 'Answer')
COLORS = ('Blue', 'Green')


def require(ok, message):
    if not ok:
        raise ValueError(message)


def ref(name):
    return {'Ref': name}


def arn(name):
    return {'Fn::GetAtt': [name, 'Arn']}


def slot(color, name='Answer'):
    require(color in COLORS, 'Unknown slot')
    return name if color == 'Blue' else 'Green' + name


def version(template, color):
    r = template['Resources']
    values = {r[slot(color, worker)]['Properties']['Environment']['Variables']['GEE_REVISION']
              for worker in ('FindAnswer', 'FactCheck')}
    require(len(values) == 1 and re.fullmatch('[a-f0-9]{16}', next(iter(values))), 'Mismatched workers')
    return next(iter(values))


def routed(template):
    return template['Resources']['Target']['Properties']['IntegrationUri'] == arn('Router')


def route_vars(template):
    return template['Resources']['Router']['Properties']['Environment']['Variables']


def active(template, observed):
    require(template['Resources']['Probe']['Properties']['State'] == 'DISABLED', 'Unexpected probe')
    if not routed(template):
        require(template['Resources']['Target']['Properties']['IntegrationUri'] == arn('Answer')
                and version(template, 'Blue') == observed, 'Unexpected legacy target')
        return 'Blue'
    colors = [c for c in COLORS if route_vars(template).get(c.upper()) == observed]
    require(len(colors) == 1 and version(template, colors[0]) == observed, 'Live page and service disagree')
    return colors[0]


def drain(template, observed):
    """Remove the older mapping before reusing its slot. The live browser keeps its route."""
    live = active(template, observed)
    t = copy.deepcopy(template)
    if routed(t):
        retired = 'GREEN' if live == 'Blue' else 'BLUE'
        route_vars(t).pop(retired, None)
        route_vars(t).pop(retired + '_CHAT', None)
        t['Outputs']['Revision'] = {'Value': observed}
        t['Outputs']['Function'] = {'Value': ref(slot(live))}
    return t


def stage(template, observed, build, artifacts):
    """Only the inactive functions may change. Pin both S3 versions independently."""
    live = active(template, observed)
    dest = 'Green' if live == 'Blue' else 'Blue'
    rev = version(build, 'Blue')
    require(rev == build['Outputs']['Revision']['Value'] and rev != observed, 'No distinct candidate')
    require(template == drain(template, observed), 'Drain the older mapping first')
    require(set(artifacts) == {'CodeKey','WorkerKey','CodeVersion','WorkerVersion'}
            and all(isinstance(v, str) and v and v != 'null' for v in artifacts.values()), 'Missing immutable artifact')
    t = copy.deepcopy(template)
    r = t['Resources']
    def rename(value):
        if isinstance(value, dict):
            return {k: rename(v) for k, v in value.items()}
        if isinstance(value, list):
            return [rename(v) for v in value]
        return slot(dest, value) if value in PARTS else value
    for name in PARTS:
        item = rename(build['Resources'][name])
        props = item['Properties']
        if name in ('FindAnswer', 'FactCheck', 'Answer'):
            if name == 'Answer':
                props['Environment']['Variables']['GEE_SLOT'] = dest.lower()
            elif dest == 'Green':
                props['FunctionName'] += '-green'
            if dest == 'Green':
                for k in ('S3Key','S3ObjectVersion'):
                    props['Code'][k] = artifacts[props['Code'][k]['Ref']]
        r[slot(dest, name)] = item
    if 'Router' not in r:
        require(live == 'Blue' and not routed(t), 'Missing router')
        r['RouterRole'] = {'Type':'AWS::IAM::Role','Properties':{
            'AssumeRolePolicyDocument':copy.deepcopy(r['Role']['Properties']['AssumeRolePolicyDocument']),
            'Policies':[{'PolicyName':'InvokeAnswerSlots','PolicyDocument':{'Version':'2012-10-17','Statement':[
                {'Effect':'Allow','Action':'lambda:InvokeFunction','Resource':[arn(slot(c)) for c in COLORS]},
                {'Effect':'Allow','Action':['logs:CreateLogStream','logs:PutLogEvents'],'Resource':arn('Log')}
            ]}}]}}
        r['Router'] = {'Type':'AWS::Lambda::Function','Properties':{
            'Runtime':'python3.13','Handler':'index.handler','Timeout':28,'MemorySize':512,
            'Role':arn('RouterRole'),'LoggingConfig':copy.deepcopy(r['Answer']['Properties']['LoggingConfig']),
            'Code':{'ZipFile':Path(__file__).with_name('router.py').read_text()},
            'Environment':{'Variables':{'BLUE_FN':ref('Answer'),'GREEN_FN':ref('GreenAnswer'),'BLUE':observed}}
        }}
        r['RouterInvoke'] = copy.deepcopy(r['Invoke'])
        r['RouterInvoke']['Properties']['FunctionName'] = ref('Router')
    require(version(t, dest) == rev and active(t, observed) == live, 'Inconsistent slot mapping')
    return t, (artifacts if dest == 'Blue' else {})


def enable(template, observed, verified):
    live = active(template, observed)
    dest = 'Green' if live == 'Blue' else 'Blue'
    require(verified != observed and version(template, dest) == verified, 'Candidate not verified')
    t = copy.deepcopy(template)
    route_vars(t)[dest.upper()] = verified
    # The previous gateway must continue accepting rights requests during the rollout.
    # Advertise chat only for a revision that passed the private conversation test.
    route_vars(t)[dest.upper() + '_CHAT'] = verified
    t['Resources']['Router']['Properties']['Code'] = {
        'ZipFile': Path(__file__).with_name('router.py').read_text()
    }
    r = t['Resources']
    r['Target']['DependsOn'] = 'RouterInvoke'
    r['Target']['Properties']['IntegrationUri'] = arn('Router')
    t['Outputs']['Revision'] = {'Value': verified}
    t['Outputs']['Function'] = {'Value': ref(slot(dest))}
    require(active(t, observed) == live and active(t, verified) == dest, 'Missing route')
    return t
