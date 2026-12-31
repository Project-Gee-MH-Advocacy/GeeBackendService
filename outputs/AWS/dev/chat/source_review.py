"""Local review queue. No text, identifiers of users, or browser events in the report."""
from datetime import date, datetime, timezone
from hashlib import sha256
import json

# Checks cover the packaged material only, not a professional opinion or live legal currency.
CHECKED = '2026-12-31'
MAX_AGE_DAYS = 90
APPROVED = {
    "notice": "3096a4ef34207e158bcad328a9ef2b0da95d784e2f08dc9f7973f9e668bb8f5d",
    "advisor": "388452791e2912e238ad57368e82e52a5a729fc408a53723b4a6903b0958a596",
    "hearing": "829d6c3624a0c022b153e9234c8eaddcfb7969f93133661934c9e32ef544c031",
    "form": "46cee8997e94b9058108b890d4b89c8be6293adaa7171e4e20463f6ba0c3cef3",
    "board": "a6f2457562e4ee2771491ae08ff9d964d263ac427c8486223ce08056c0b6324a",
    "fraser": "34670489801a562584d29770e9b93132787ceddd86e4bb03530caf1149724377"
}

def fingerprint(key, ref, facts):
    claims = [facts[key]] + ([facts['panel']] if key == 'hearing' else [])
    data = [ref[k] for k in ('asset','seq','part','url','location','excerpt','directory')]
    return sha256(json.dumps([data,claims],ensure_ascii=False).encode()).hexdigest()

def inspect(refs, facts, known, today=None, checked=CHECKED):
    today = today or datetime.now(timezone.utc).date()
    age = (today - date.fromisoformat(checked)).days
    report = {}
    for key, approved in known.items():
        ref = refs.get(key)
        flags = []
        if not ref:
            flags.append('Missing reference')
        elif fingerprint(key, ref, facts) != approved:
            flags.append('Source or answer changed')
        if not 0 <= age <= MAX_AGE_DAYS:
            flags.append('Recheck due')
        if ref and any(other != key and row['part']==ref['part'] and
                       any(row[k]!=ref[k] for k in ('asset','seq','url','excerpt'))
                       for other,row in refs.items()):
            flags.append('Conflicting copies')
        report[key] = dict(checked=checked, flags=flags, professional='No professional review recorded')
    return report

def reviewed(refs, facts):
    report = inspect(refs, facts, APPROVED)
    return {k:dict(ref,review=report[k]) for k,ref in refs.items() if k in report}

if __name__ == '__main__':
    from engine import evidence, FACTS
    try:
        sources = evidence()
    except (OSError,ValueError,KeyError,IndexError):
        sources = {}
    queue = inspect(sources, FACTS, APPROVED)
    for key, row in queue.items():
        print(key, row['checked'], ', '.join(row['flags']) or 'Matches reviewed snapshot', row['professional'], sep=' | ')
    raise SystemExit(int(any(row['flags'] for row in queue.values())))
