"""Fictional-only continuous testing and deployment package. Never publishes to production."""
import json
from pathlib import Path
resources={}
def ref(n):return {'Ref':n}
def arn(n):return {'Fn::GetAtt':[n,'Arn']}
def sub(s):return {'Fn::Sub':s}
def add(n,t,**p):resources[n]=dict(Type='AWS::'+t,Properties=p)
def policy(*s):return dict(Version='2012-10-17',Statement=list(s))
def allow(actions,r,**kwargs):return dict(Effect='Allow',Resource=r,Action=actions.split(),**kwargs)
def role(id,service,statements):
 add(id,'IAM::Role',AssumeRolePolicyDocument=policy(dict(Effect='Allow',Principal={'Service':service+'.amazonaws.com'},Action='sts:AssumeRole')),Policies=[dict(PolicyName='SyntheticDevOnly',PolicyDocument=policy(*statements))])
name='project-g-synthetic-dev'
add('BuildKey','KMS::Key',EnableKeyRotation=True,KeyPolicy=policy(allow('kms:*','*',Principal={'AWS':sub('arn:aws:iam::${AWS::AccountId}:root')}),allow('kms:Encrypt kms:Decrypt kms:GenerateDataKey* kms:ReEncrypt* kms:DescribeKey','*',Principal={'Service':'logs.ca-central-1.amazonaws.com'},Condition={'ArnEquals':{'kms:EncryptionContext:aws:logs:arn':sub('arn:aws:logs:ca-central-1:${AWS::AccountId}:log-group:/aws/codebuild/project-g-synthetic-dev')}})))
add('Artifacts','S3::Bucket',PublicAccessBlockConfiguration={k:True for k in ['BlockPublicPolicy','IgnorePublicAcls','BlockPublicAcls','RestrictPublicBuckets']},VersioningConfiguration={'Status':'Enabled'},BucketEncryption={'ServerSideEncryptionConfiguration':[{'ServerSideEncryptionByDefault':{'SSEAlgorithm':'aws:kms','KMSMasterKeyID':arn('BuildKey')}}]},LifecycleConfiguration={'Rules':[{'Status':'Enabled','ExpirationInDays':30,'NoncurrentVersionExpiration':{'NoncurrentDays':7}}]})
add('Private','S3::BucketPolicy',Bucket=ref('Artifacts'),PolicyDocument=policy(dict(Effect='Deny',Action='s3:*',Principal='*',Resource=[arn('Artifacts'),sub('${Artifacts.Arn}/*')],Condition={'Bool':{'aws:SecureTransport':'false'}})))
add('Source','CodeCommit::Repository',RepositoryName=name,KmsKeyId=arn('BuildKey'))
add('Log','Logs::LogGroup',LogGroupName='/aws/codebuild/'+name,RetentionInDays=30,KmsKeyId=arn('BuildKey'))
common=[allow('s3:GetBucketVersioning s3:GetBucketLocation s3:GetBucketAcl',arn('Artifacts')),allow('s3:GetObject s3:GetObjectVersion s3:PutObject',sub('${Artifacts.Arn}/*')),allow('kms:GenerateDataKey kms:Decrypt kms:Encrypt kms:DescribeKey kms:ReEncrypt*',arn('BuildKey'))]
role('Runner','codebuild',common+[allow('logs:CreateLogStream logs:PutLogEvents',arn('Log'))])
add('Tests','CodeBuild::Project',Name=name,Source={'Type':'CODEPIPELINE','BuildSpec':'outputs/AWS/dev/buildspec.yml'},Artifacts={'Type':'CODEPIPELINE'},ServiceRole=arn('Runner'),EncryptionKey=arn('BuildKey'),TimeoutInMinutes=20,Environment=dict(Type='LINUX_CONTAINER',ComputeType='BUILD_GENERAL1_SMALL',Image='aws/codebuild/standard:7.0',PrivilegedMode=False),LogsConfig={'CloudWatchLogs':{'Status':'ENABLED','GroupName':ref('Log')}})
role('Orchestrator','codepipeline',common+[allow('codecommit:CancelUploadArchive codecommit:GetBranch codecommit:GetCommit codecommit:GetUploadArchiveStatus codecommit:UploadArchive',arn('Source')),allow('codebuild:StartBuild codebuild:BatchGetBuilds',arn('Tests'))])
def stage(n,c,provider,config,out,inputs=[]):
 action={'Name':n,'ActionTypeId':dict(Category=c,Owner='AWS',Provider=provider,Version='1'),'Configuration':config,'OutputArtifacts':[{'Name':out}],'InputArtifacts':[{'Name':x} for x in inputs]}
 return {'Name':n,'Actions':[action]}
add('Delivery','CodePipeline::Pipeline',Name=name,RoleArn=arn('Orchestrator'),ArtifactStore={'Type':'S3','Location':ref('Artifacts'),'EncryptionKey':{'Type':'KMS','Id':arn('BuildKey')}},Stages=[stage('Source','Source','CodeCommit',{'RepositoryName':{'Fn::GetAtt':['Source','Name']},'BranchName':'dev','PollForSourceChanges':'false'},'Snapshot'),stage('Verify','Build','CodeBuild',{'ProjectName':ref('Tests')},'VerifiedDevBundle',['Snapshot'])])
role('Trigger','events',[allow('codepipeline:StartPipelineExecution',sub('arn:aws:codepipeline:ca-central-1:${AWS::AccountId}:${Delivery}'))])
add('Changes','Events::Rule',State='DISABLED',EventPattern={'source':['aws.codecommit'],'detail-type':['CodeCommit Repository State Change'],'resources':[arn('Source')],'detail':{'event':['referenceCreated','referenceUpdated'],'referenceType':['branch'],'referenceName':['dev']}},Targets=[dict(Id='Verify',Arn=sub('arn:aws:codepipeline:ca-central-1:${AWS::AccountId}:${Delivery}'),RoleArn=arn('Trigger'))])
add('Accounts','Cognito::UserPool',UserPoolName=name,UsernameAttributes=['email'],UsernameConfiguration={'CaseSensitive':False},AdminCreateUserConfig={'AllowAdminCreateUserOnly':True,'InviteMessageTemplate':{'EmailSubject':'Project G DEV invitation','EmailMessage':'Use {username} and the temporary password {####} to finish setup. Change it at first sign-in. Your access code is delivered separately.'}},MfaConfiguration='ON',EnabledMfas=['SOFTWARE_TOKEN_MFA'],Policies={'PasswordPolicy':{'MinimumLength':15,'RequireUppercase':True,'RequireLowercase':True,'RequireNumbers':True,'RequireSymbols':True,'TemporaryPasswordValidityDays':1}},AccountRecoverySetting={'RecoveryMechanisms':[{'Name':'admin_only','Priority':1}]})
add('AccountClient','Cognito::UserPoolClient',UserPoolId=ref('Accounts'),ClientName=name,ExplicitAuthFlows=['ALLOW_ADMIN_USER_PASSWORD_AUTH','ALLOW_REFRESH_TOKEN_AUTH'],EnableTokenRevocation=True,PreventUserExistenceErrors='ENABLED',AccessTokenValidity=15,IdTokenValidity=15,RefreshTokenValidity=8,TokenValidityUnits=dict(AccessToken='minutes',IdToken='minutes',RefreshToken='hours'))
Path('Delivery.json').write_text(json.dumps(dict(Resources=resources,Outputs={'Pool':{'Value':ref('Accounts')},'Client':{'Value':ref('AccountClient')}}),indent=2))
