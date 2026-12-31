"""Bundle the private login worker with the identity stack for CloudFormation."""
from pathlib import Path
import textwrap,sys
root=Path(__file__).resolve().parent
def build():
    template=(root/'Identity.yml').read_text()
    source=(root/'member_auth.py').read_text()+'\n'+(root/'login_gateway.py').read_text().replace('from member_auth import MemberAuth,Denied,require,ROLES','')
    assert 'from member_auth' not in source
    compile(source,'index.py','exec')
    return template.replace('  Sessions:\n','''  LogKey:
    Type: AWS::KMS::Key
    DeletionPolicy: Retain
    UpdateReplacePolicy: Retain
    Properties:
      EnableKeyRotation: true
      KeyPolicy:
        Version: '2012-10-17'
        Statement:
          - Effect: Allow
            Principal: {AWS: !Sub 'arn:aws:iam::${AWS::AccountId}:root'}
            Action: kms:*
            Resource: '*'
          - Effect: Allow
            Principal: {Service: !Sub 'logs.${AWS::Region}.amazonaws.com'}
            Action: [kms:Encrypt, kms:Decrypt, kms:ReEncrypt*, kms:GenerateDataKey*, kms:DescribeKey]
            Resource: '*'
            Condition:
              ArnEquals:
                kms:EncryptionContext:aws:logs:arn: !Sub 'arn:aws:logs:${AWS::Region}:${AWS::AccountId}:log-group:/project-g/private/login'
  LoginLog:
    Type: AWS::Logs::LogGroup
    Properties: {LogGroupName: /project-g/private/login, KmsKeyId: !GetAtt LogKey.Arn, RetentionInDays: 90}
  LoginRole:
    Type: AWS::IAM::Role
    Properties:
      AssumeRolePolicyDocument:
        Version: '2012-10-17'
        Statement:
          - Effect: Allow
            Principal: {Service: lambda.amazonaws.com}
            Action: sts:AssumeRole
      Policies:
        - PolicyName: SignIn
          PolicyDocument:
            Version: '2012-10-17'
            Statement:
              - Effect: Allow
                Action: [logs:CreateLogStream, logs:PutLogEvents]
                Resource: !GetAtt LoginLog.Arn
              - Effect: Allow
                Action: [cognito-idp:AdminInitiateAuth, cognito-idp:AdminRespondToAuthChallenge, cognito-idp:AdminGetUser, cognito-idp:DescribeUserPoolClient]
                Resource: !GetAtt Accounts.Arn
              - Effect: Allow
                Action: dynamodb:GetItem
                Resource: !GetAtt Sessions.Arn
              - Effect: Allow
                Action: [dynamodb:PutItem, dynamodb:UpdateItem, dynamodb:DeleteItem]
                Resource: !GetAtt Sessions.Arn
                Condition:
                  ForAllValues:StringLike:
                    dynamodb:LeadingKeys: ['challenge#*','session#*','limit#*']
              - Effect: Allow
                Action: [kms:Decrypt,kms:Encrypt,kms:GenerateDataKey,kms:DescribeKey]
                Resource: !GetAtt SessionKey.Arn
                Condition:
                  StringEquals: {kms:ViaService: !Sub 'dynamodb.${AWS::Region}.amazonaws.com'}
  Login:
    Type: AWS::Lambda::Function
    Properties:
      Runtime: python3.13
      Role: !GetAtt LoginRole.Arn
      Handler: index.handler
      Timeout: 15
      MemorySize: 256
      LoggingConfig: {LogGroup: !Ref LoginLog}
      Environment:
        Variables: {POOL: !Ref Accounts, CLIENT: !Ref ServerClient, TABLE: !Ref Sessions}
      Code:
        ZipFile: |
'''+textwrap.indent(source,'          ')+'\n  Sessions:\n').replace('Outputs:\n','Outputs:\n  LoginFunction: {Value: !Ref Login}\n')
if __name__=='__main__':Path(sys.argv[1]).write_text(build())
