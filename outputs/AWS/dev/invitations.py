"""Test mail is restricted to one explicitly selected, verified DEV mailbox."""
import re

def send(s,alias,password):
    if not re.fullmatch(r'[a-z0-9._+-]+@example\.invalid',alias) or alias=='admin@example.invalid':
        raise ValueError('Synthetic member required')
    if not re.fullmatch(r'Aa1![A-Za-z0-9_-]{32}',password):
        raise ValueError('Generated temporary password required')
    api=s.client('sesv2')
    addresses=[]
    params={}
    while True:
        page=api.list_email_identities(**params)
        for item in page['EmailIdentities']:
            if item['IdentityType']!='EMAIL_ADDRESS':continue
            addr=item['IdentityName']
            identity=api.get_email_identity(EmailIdentity=addr)
            if {'Key':'ProjectGee','Value':'SoleDevMailbox'} in identity.get('Tags',[]):addresses.append((addr,identity))
        if not page.get('NextToken'):break
        params={'NextToken':page['NextToken']}
    if len(addresses)!=1 or not addresses[0][1].get('VerifiedForSendingStatus'):
        raise ValueError('Verify the sole DEV mailbox first')
    addr=addresses[0][0]
    body=f"""Project Gee | DEV invitation

This is a fictional account for testing. It cannot open the public site or real records.

Invited test address: {alias}
Temporary password: {password}

Use the separate DEV preview on the project Mac. Choose the role specified by the administrator, select Create account and enter the test address and access code supplied separately. After registration, sign in with the temporary password, set a unique password and enrol an authenticator. The invitation expires after 24 hours or when this disposable preview closes, whichever comes first.

Keep this message private. If you did not request this test, ignore it."""
    result=api.send_email(FromEmailAddress=addr,Destination={'ToAddresses':[addr]},
        Content={'Simple':{'Subject':{'Data':'Project Gee | Fictional DEV invitation'},'Body':{'Text':{'Data':body}}}},
        EmailTags=[dict(Name='Environment',Value='ProjectGeeDEV')])
    return result['MessageId']
