"""Build the isolated DEV variant. No public integration or production references."""
from pathlib import Path
import sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'prod'))
import build_identity

def build():
    text=build_identity.build()
    for old,new in [
        ('isolated production','isolated synthetic DEV'),
        ('project-g-production','project-g-synthetic-identity-dev'),
        ('/project-g/private/login','/project-g/dev/private/login'),
        ("{'gabrielisntcrazy.com','www.gabrielisntcrazy.com'}","{'127.0.0.1:47921'}"),
        ("'/session','/logout'","'/session','/touch','/logout'"),
        ("if path=='/session':","if path in ('/session','/touch'):"),
        ("{'role':auth.check(token)['role']}","auth.check(token,touch=path=='/touch')"),
        ('Outputs:\n',"""  AnswerHashes:
    Type: AWS::SecretsManager::Secret
    Properties:
      Description: Synthetic registration hashes only
      KmsKeyId: !GetAtt SessionKey.Arn
      SecretString: '{}'
Outputs:
  Answers: {Value: !Ref AnswerHashes}
""")]:
        if old not in text:raise ValueError(old)
        text=text.replace(old,new)
    if 'gabrielisntcrazy' in text or 'project-g-production' in text:raise ValueError('unsafe DEV build')
    return text

if __name__=='__main__':Path(sys.argv[1]).write_text(build())
