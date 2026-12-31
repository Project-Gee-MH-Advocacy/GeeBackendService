"""Private server-side Cognito challenge flow. No public HTTP routes.

A separate invitation verifier must populate grant#<sub> after owner approval,
role checks and acceptance. The session table stores only hashed handles.
"""
import base64
import hashlib
import hmac
import secrets
import time

ROLES = {'Friend or Family Member', 'Medical Treatment Provider',
         'Retained Legal Counsel', 'admin'}


class Denied(Exception):
    pass


def require(condition):
    if not condition:
        raise Denied('Access denied')


def key(prefix, token):
    require(isinstance(token, str) and 40 <= len(token) <= 128)
    return prefix + '#' + hashlib.sha256(token.encode()).hexdigest()


class MemberAuth:
    def __init__(self, idp, table, pool, client, secret, clock=time.time):
        self.idp, self.table, self.pool = idp, table, pool
        self.client, self.secret, self.clock = client, secret, clock

    def credentials(self, username):
        digest = hmac.digest(self.secret.encode(), (username + self.client).encode(), 'sha256')
        return {'USERNAME': username, 'SECRET_HASH': base64.b64encode(digest).decode()}

    def get(self, pk):
        item = self.table.get_item(Key={'pk': pk}, ConsistentRead=True).get('Item')
        require(item)
        return item

    def grant(self, username, role):
        account = self.idp.admin_get_user(UserPoolId=self.pool, Username=username)
        require(account['Enabled'] and account['UserStatus'] == 'CONFIRMED')
        subject = next((a['Value'] for a in account['UserAttributes'] if a['Name']=='sub'), None)
        require(subject and role in ROLES)
        row = self.get('grant#' + subject)
        require(row.get('active') is True and row.get('verified') is True and
                row.get('role') == role and row.get('version', 0) > 0)
        return subject, row['version']

    def begin(self, username, password, role):
        require(role in ROLES and isinstance(username,str) and 3 <= len(username) <= 32)
        require(isinstance(password,str) and 0 < len(password) <= 256)
        username = username.lower()
        response = self.idp.admin_initiate_auth(UserPoolId=self.pool, ClientId=self.client,
            AuthFlow='ADMIN_USER_PASSWORD_AUTH',
            AuthParameters={**self.credentials(username), 'PASSWORD':password})
        return self.transition(response, username, role, False)

    def transition(self, response, username, role, mfa):
        token = secrets.token_urlsafe(32)
        now = int(self.clock())
        if 'AuthenticationResult' in response:
            require(mfa and response['AuthenticationResult'].get('AccessToken'))
            subject, version = self.grant(username, role)
            self.table.put_item(Item=dict(pk=key('session',token), username=username,
                role=role, subject=subject, version=version, expires=now+28800, idle=now+900),
                ConditionExpression='attribute_not_exists(pk)')
            return {'session':token}
        step = response.get('ChallengeName')
        require(step in ('NEW_PASSWORD_REQUIRED','SOFTWARE_TOKEN_MFA','MFA_SETUP'))
        session = response['Session']
        result = {'challenge':step, 'handle':token}
        if step == 'MFA_SETUP':
            setup = self.idp.associate_software_token(Session=session)
            result['setupKey'] = setup['SecretCode']
            session = setup['Session']
        self.table.put_item(Item=dict(pk=key('challenge',token), username=username,
            role=role, step=step, challenge=session, expires=now+180),
            ConditionExpression='attribute_not_exists(pk)')
        return result

    def answer(self, token, value):
        row = self.table.delete_item(Key={'pk':key('challenge',token)},
            ReturnValues='ALL_OLD').get('Attributes')
        require(row and row['expires'] > self.clock() and isinstance(value,str))
        username, step, session = row['username'], row['step'], row['challenge']
        answers = self.credentials(username)
        if step == 'NEW_PASSWORD_REQUIRED':
            require(15 <= len(value) <= 256)
            answers['NEW_PASSWORD'] = value
        else:
            require(value.isascii() and value.isdigit() and len(value)==6)
            if step == 'MFA_SETUP':
                verified = self.idp.verify_software_token(Session=session, UserCode=value)
                require(verified['Status']=='SUCCESS')
                session = verified['Session']
            else:
                require(step == 'SOFTWARE_TOKEN_MFA')
                answers['SOFTWARE_TOKEN_MFA_CODE'] = value
        response = self.idp.admin_respond_to_auth_challenge(UserPoolId=self.pool,
            ClientId=self.client, ChallengeName=step, ChallengeResponses=answers, Session=session)
        return self.transition(response, username, row['role'], step in ('MFA_SETUP','SOFTWARE_TOKEN_MFA'))

    def check(self, token, touch=False):
        pk = key('session',token)
        row = self.get(pk)
        now = int(self.clock())
        require(row['expires'] > now and row['idle'] > now)
        require(self.grant(row['username'],row['role']) == (row['subject'],row['version']))
        if touch:
            self.table.update_item(Key={'pk':pk}, UpdateExpression='SET idle = :deadline',
                ConditionExpression='attribute_exists(pk) AND idle > :now AND expires > :now',
                ExpressionAttributeValues={':now':now, ':deadline':min(now+900,row['expires'])})
        return {'subject':row['subject'], 'role':row['role']}

    def logout(self, token):
        self.table.delete_item(Key={'pk':key('session',token)})
