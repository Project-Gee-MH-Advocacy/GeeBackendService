import java.util.*;

/** Anonymous fixed-width events only. No answer, subject or client identity is accepted. */
public final class AnswerMetrics extends Web {
    private final Aws aws;
    public AnswerMetrics() { this(new Aws(null,"ca-central-1",2)); }
    AnswerMetrics(Aws aws) {this.aws=aws;}
    static Map<String,Object> counts(String code) {
        require(code.matches("a[0-4][01][01](?:[0-5](?:7(?:[1-6]{0,12}|[89]))?)?|r[01]|b[0-3]"));
        int score=code.charAt(1)-'0';
        if(code.startsWith("r")) return map("RatedAnswer",1,"CorrectAnswer",score,"WrongAnswer",1-score);
        if(code.startsWith("b")) return map("BugReports",1,"BugAnswer",bit(score==0),"BugSource",bit(score==1),"BugInterface",bit(score==2),"BugOther",bit(score==3));
        int miss=code.charAt(2)-'0',slow=code.charAt(3)-'0',check=code.length()>4?code.charAt(4)-'0':0;
        boolean failed=check>=2&&check<=4;
        var out=map("Answers",1,"Confidence",score*25,"LowConfidence",bit(score<=2),"NoMatch",miss,"SlowAnswer",slow,
            "Friction",miss|slow,"AutoPass",bit(check==1),"AutoWrongAnswer",bit(failed),"AutoUngraded",bit(check==0||check==5),
            "AutoCheckError",bit(check==5),"IntentMismatch",bit(check==2),"WordingMismatch",bit(check==3),
            "SourceMismatch",bit(check==4),"HighConfidenceMismatch",bit(score==4&&failed));
        if(code.length()>5) {
            String marks=code.substring(6);
            boolean incomplete=marks.equals("8");
            require(Arrays.equals(marks.chars().toArray(),marks.chars().sorted().toArray()));
            require(incomplete||check==0&&marks.isEmpty()||check==1&&marks.matches("1+")||failed&&(marks.equals("9")||marks.matches(".*[2-6].*")));
            int[] n=new int[10];
            marks.chars().forEach(c->n[c-'0']++);
            out.putAll(map("ClaimAudits",1,"ClaimsSupported",n[1],"ClaimsContradicted",n[2],"ClaimsUnsubstantiated",n[3],
                "ClaimsMissingCondition",n[4],"ClaimsWrongNumber",n[5],"ClaimsInvalidEvidence",n[6],"ClaimAuditIncomplete",bit(incomplete),
                "NoFactualClaim",bit(marks.isEmpty()),"ClaimRepliesPassed",bit(check==1&&!incomplete),
                "ClaimRepliesBlocked",bit(failed&&!incomplete),"ClaimsPresented",check==1&&!incomplete?marks.length():0,"ClaimRouteBlocked",n[9]));
        }
        return out;
    }
    static Map<String,Object> reply(int code) { return map("statusCode",code,"headers",Map.of("cache-control","no-store"),"body",""); }
    public Map<String,Object> handleRequest(Map<String,Object> event) {
        String host=str(event,"requestContext","domainName");
        var h=obj(event.get("headers"));
        String mode=str(h,"x-gee-metrics");
        if(!Set.of("gabrielisntcrazy.com","www.gabrielisntcrazy.com","projectgee.com","www.projectgee.com").contains(host)
            ||!str(h,"origin").equals("https://"+host)||!Set.of("1","check").contains(mode)
            ||!h.getOrDefault("sec-fetch-site","same-origin").equals("same-origin")||!str(h,"authorization").isEmpty()
            ||!str(h,"cookie").isEmpty()||!list(event.get("cookies")).isEmpty()) return reply(403);
        if(!str(event,"requestContext","http","method").equals("POST")||!str(event,"rawPath").equals("/answer-metrics")
            ||!str(event,"rawQueryString").isEmpty()||Boolean.TRUE.equals(event.get("isBase64Encoded"))
            ||!str(h,"content-type").split(";",2)[0].equals("text/plain")) return reply(400);
        Map<String,Object> values;
        try {values=counts(str(event,"body"));} catch(IllegalArgumentException invalid) {return reply(400);}
        var dims=List.of(Map.of("Name","Service","Value","GeeGateway"),Map.of("Name","Suite","Value",mode.equals("1")?"LiveAnswers":"LiveValidation"));
        String when=stamp(System.currentTimeMillis()/10000*10);
        var metrics=values.entrySet().stream().map(e->map("MetricName",e.getKey(),"Value",e.getValue(),
            "Dimensions",dims,"Timestamp",when,"StorageResolution",1,"Unit",e.getKey().equals("Confidence")?"Percent":"Count")).toList();
        try { aws.call("cloudwatch","PutMetricData",map("Namespace","ProjectGee/PROD","MetricData",metrics)); return reply(204); }
        catch(RuntimeException unavailable) {return reply(503);}
    }
}
