"""Render an offline plan from the deployed template and the served HTML. Never spends AWS credentials."""
from pathlib import Path
import argparse
import json
import re
from slots import active, drain, enable, stage, version, require, slot


def observed(page):
    markers = re.findall(rb'const catalog=\{"version":"([0-9a-f]{16})"', page)
    require(len(markers) == 2 and markers[0] == markers[1], 'Expected matching page and story versions')
    return markers[0].decode()


def plan(template, page, phase, build=None, artifacts=None, verified=None):
    live = observed(page)
    color = active(template, live)
    dest = 'Green' if color == 'Blue' else 'Blue'
    overrides = {}
    if phase == 'drain':
        target = drain(template, live)
    elif phase == 'stage':
        target, overrides = stage(template, live, build, artifacts)
    elif phase == 'enable':
        target = enable(template, live, verified)
    else:
        raise ValueError('Unexpected phase')
    require(active(target, live) == color, 'Plan would disconnect the live page')
    return target, overrides, slot(dest)


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('phase',choices=['drain','stage','enable'])
    cli.add_argument('deployed',type=Path)
    cli.add_argument('page',type=Path)
    cli.add_argument('output',type=Path)
    cli.add_argument('--build',type=Path)
    cli.add_argument('--artifacts',type=Path)
    cli.add_argument('--verified',help='Only after the candidate passed its private probe and a sourced answer')
    opts = cli.parse_args()
    load = lambda p: json.loads(p.read_text()) if p else None
    template = load(opts.deployed)
    target, overrides, name = plan(template,opts.page.read_bytes(),opts.phase,
                                   load(opts.build),load(opts.artifacts),opts.verified)
    opts.output.mkdir(exist_ok=False)
    (opts.output/'template.json').write_text(json.dumps(target,separators=(',',':')))
    (opts.output/'parameters.json').write_text(json.dumps([
        {'ParameterKey':k,'ParameterValue':overrides[k]} if k in overrides
        else {'ParameterKey':k,'UsePreviousValue':True} for k in template['Parameters']]))
    print('Candidate logical ID:',name,'  Template changed:',target!=template)
