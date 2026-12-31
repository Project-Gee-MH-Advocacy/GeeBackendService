'use strict';

const { readFileSync } = require('node:fs');
const { join } = require('node:path');

const ref = Ref => ({ Ref });
const arn = id => ({ 'Fn::GetAtt': [id, 'Arn'] });
const sub = value => ({ 'Fn::Sub': value });
const resource = (Type, Properties) => ({ Type, Properties });
const policy = statement => ({ Version: '2012-10-17', Statement: [statement] });
const role = (Service, Action, Resource, Condition) => resource('AWS::IAM::Role', {
  AssumeRolePolicyDocument: policy({
    Effect: 'Allow', Action: 'sts:AssumeRole', Principal: { Service }, Condition
  }),
  Policies: [{ PolicyName: 'CanaryOnly', PolicyDocument: policy({ Effect: 'Allow', Action, Resource }) }]
});

const metric = (Id, MetricName) => ({
  Id, ReturnData: false,
  MetricStat: {
    Period: 300, Stat: 'Sum',
    Metric: {
      Namespace: 'AWS/Lambda', MetricName,
      Dimensions: [{ Name: 'FunctionName', Value: ref('Probe') }]
    }
  }
});
// The public GET can still succeed when a real page load failed to increment.
const counterFailures = (Id, site) => ({
  Id, ReturnData: false,
  MetricStat: {
    Period: 300, Stat: 'Sum',
    Metric: {
      Namespace: 'ProjectGee/PublicWeb', MetricName: 'CounterFailures',
      Dimensions: [{ Name: 'Site', Value: site }]
    }
  }
});
const actions = { 'Fn::If': ['Notify', [ref('AlarmTopic')], ref('AWS::NoValue')] };

const template = {
  AWSTemplateFormatVersion: '2010-09-09',
  Description: 'Independent Project Gee production health checks',
  Parameters: {
    AlarmTopic: {
      Type: 'String', Default: '',
      AllowedPattern: '^$|^arn:aws:sns:ca-central-1:[0-9]{12}:[a-zA-Z0-9_-]{1,256}$',
      Description: 'Optional existing SNS topic for approved alarm and recovery notifications'
    }
  },
  Conditions: { Notify: { 'Fn::Not': [{ 'Fn::Equals': [ref('AlarmTopic'), ''] }] } },
  Resources: {
    Log: resource('AWS::Logs::LogGroup', {
      LogGroupName: sub('/aws/lambda/${AWS::StackName}'), RetentionInDays: 7
    }),
    ProbeRole: role('lambda.amazonaws.com', ['logs:CreateLogStream', 'logs:PutLogEvents'], arn('Log')),
    Probe: resource('AWS::Lambda::Function', {
      FunctionName: ref('AWS::StackName'), Runtime: 'nodejs24.x', Handler: 'index.handler',
      MemorySize: 256, Timeout: 25, Role: arn('ProbeRole'),
      Code: { ZipFile: readFileSync(join(__dirname, 'canary.cjs'), 'utf8') }
    }),
    NoReplay: resource('AWS::Lambda::EventInvokeConfig', {
      FunctionName: ref('Probe'), Qualifier: '$LATEST',
      MaximumRetryAttempts: 0, MaximumEventAgeInSeconds: 60
    }),
    Group: resource('AWS::Scheduler::ScheduleGroup', { Name: ref('AWS::StackName') }),
    ScheduleRole: role('scheduler.amazonaws.com', 'lambda:InvokeFunction', arn('Probe'), {
      StringEquals: { 'aws:SourceAccount': ref('AWS::AccountId') },
      ArnEquals: { 'aws:SourceArn': arn('Group') }
    }),
    Schedule: {
      DependsOn: 'NoReplay',
      ...resource('AWS::Scheduler::Schedule', {
        Name: ref('AWS::StackName'), GroupName: ref('Group'), State: 'ENABLED',
        // Offset the invocation from the CloudWatch period boundary to allow metric delivery.
        ScheduleExpression: 'cron(1/5 * * * ? *)', ScheduleExpressionTimezone: 'UTC',
        FlexibleTimeWindow: { Mode: 'OFF' },
        Target: {
          Arn: arn('Probe'), RoleArn: arn('ScheduleRole'),
          Input: JSON.stringify({ tick: '<aws.scheduler.scheduled-time>' }),
          RetryPolicy: { MaximumRetryAttempts: 0, MaximumEventAgeInSeconds: 60 }
        }
      })
    },
    HealthAlarm: resource('AWS::CloudWatch::Alarm', {
      AlarmName: ref('AWS::StackName'),
      AlarmDescription: 'Two consecutive periods with failed or missing probes or visitor counter errors. Check the health log, scheduler and PublicWeb CounterFailures by Site.',
      Metrics: [
        metric('runs', 'Invocations'), metric('errors', 'Errors'),
        counterFailures('gee', 'ProjectGee'), counterFailures('founder', 'Founder'),
        { Id: 'unhealthy', Expression: 'IF(FILL(runs, 0) > 0, FILL(errors, 0), 1) + FILL(gee, 0) + FILL(founder, 0)', ReturnData: true }
      ],
      ComparisonOperator: 'GreaterThanOrEqualToThreshold', Threshold: 1,
      EvaluationPeriods: 2, DatapointsToAlarm: 2, TreatMissingData: 'breaching',
      AlarmActions: actions, OKActions: actions
    })
  }
};

module.exports = template;
if (require.main === module) console.log(JSON.stringify(template, null, 2));
