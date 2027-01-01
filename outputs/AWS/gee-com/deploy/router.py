"""Forward exactly once to a verified revision. No request or response logging."""
import json
import os
import re


def response(code, body='{}'):
    return {'statusCode': code, 'headers': {'cache-control': 'no-store',
            'content-type': 'application/json', 'x-content-type-options': 'nosniff'}, 'body': body}


def chat_envelope(body):
    """Allow only bounded, explicitly accepted everyday messages. Java screens all text."""
    def text(value, limit):
        return isinstance(value, str) and 0 < len(value) <= limit and bool(value.strip())

    def unique(pairs):
        obj = dict(pairs)
        if len(obj) != len(pairs):
            raise ValueError()
        return obj

    try:
        if len(body) > 16384 or len(body.encode('utf-8')) > 16384:
            return False
        obj = json.loads(body[5:], object_pairs_hook=unique)
        if not isinstance(obj, dict) or set(obj) != {'consent', 'message', 'history'}:
            return False
        pairs = obj['history']
        return (obj['consent'] is True and text(obj['message'], 480)
                and isinstance(pairs, list) and len(pairs) <= 3
                and all(isinstance(p, dict) and set(p) == {'user', 'assistant'}
                        and text(p['user'], 480) and text(p['assistant'], 720) for p in pairs))
    except (ValueError, RecursionError):
        return False


def route(event, targets, invoke, chat_revisions=()):
    headers = event.get('headers') or {}
    context = event.get('requestContext') or {}
    domain = context.get('domainName')
    revision = headers.get('x-gee-answer')
    if (event.get('rawPath') != '/gee-answer' or context.get('http', {}).get('method') != 'POST'
            or domain not in ('projectgee.com', 'www.projectgee.com')
            or headers.get('origin') != 'https://' + domain
            or headers.get('sec-fetch-site', 'same-origin') != 'same-origin'
            or any(key.lower() in ('authorization', 'cookie', 'referer') for key in headers)
            or event.get('cookies') or event.get('rawQueryString') or event.get('isBase64Encoded')
            or not isinstance(revision, str) or not re.fullmatch('[0-9a-f]{16}', revision)
            or revision not in targets):
        return response(403)
    body = event.get('body')
    if not isinstance(body, str):
        return response(400)
    if body.startswith('chat/'):
        if revision not in chat_revisions or not chat_envelope(body):
            return response(400)
    elif not re.fullmatch(r'status|ask/[0-9]{1,4}/[0-9]{1,4}(?:[.][0-9]{1,4}){0,7}/(?:plain|words|written|next)/[01](?:/[shnwpdrocm]{1,10})?', body):
        return response(400)
    # Do not pass client IPs, optional headers, query strings, or private invocation fields.
    clean = {'rawPath': '/gee-answer', 'body': body,
             'headers': {'origin': headers['origin'], 'x-gee-answer': revision},
             'requestContext': {'domainName': domain, 'http': {'method': 'POST'}}}
    try:
        result = invoke(FunctionName=targets[revision], InvocationType='RequestResponse',
                        Payload=json.dumps(clean).encode())
        if result['StatusCode'] == 200 and not result.get('FunctionError'):
            reply = json.loads(result['Payload'].read())
            if reply.get('statusCode') in (200, 400, 403) and isinstance(reply.get('body'), str):
                return reply
    except Exception:
        pass
    return response(200, '{"state":"offline"}')


def handler(event, context):
    import boto3
    from botocore.config import Config
    targets = {os.environ[color]: os.environ[color + '_FN'] for color in ('BLUE', 'GREEN')
               if os.environ.get(color)}
    client = boto3.client('lambda', config=Config(connect_timeout=1, read_timeout=26,
                                                 retries={'total_max_attempts': 1}))
    enabled = {os.environ.get(color + '_CHAT') for color in ('BLUE', 'GREEN')
               if os.environ.get(color) == os.environ.get(color + '_CHAT')}
    return route(event, targets, client.invoke, enabled)
