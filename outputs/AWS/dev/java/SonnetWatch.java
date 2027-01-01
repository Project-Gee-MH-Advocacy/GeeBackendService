import java.util.*;

/** Canadian DEV activation service with idempotent delivery and bounded inference. */
public final class SonnetWatch extends Dev {
    static final String NAME="project-g-fixture-sonnet-watch";
    static String progress(Aws aws,String table,long at) {
        if(FictionalChat.valid(Sonnet.row(aws,table))) return "verified";
        var ready=Sonnet.readiness(aws);
        if("pending".equals(ready.get("state"))) return "pending";
        require("ready".equals(ready.get("state")));
        String state=str(FictionalChat.invoke(aws,"activate","map"),"state");
        if(Set.of("pending","cooldown").contains(state)) return state;
        require(state.equals("answered"));
        var row=map("pk",Sonnet.ACTIVATION,"chatVersion",2,"state","verified","model",Sonnet.MODEL,"verifiedAt",at,"quota",num(ready,"quota"));
        aws.call("dynamodb","PutItem",map("TableName",table,"Item",attributes(row),
            "ConditionExpression","attribute_not_exists(pk) OR attribute_not_exists(#s) OR #s <> :verified",
            "ExpressionAttributeNames",map("#s","state"),"ExpressionAttributeValues",attributes(map(":verified","verified"))));
        return "verified";
    }
    static void notice(Aws aws,String table,String owner,boolean verified) {
        String marker=verified?"notice_verified":"notice_blocked";
        if(Boolean.TRUE.equals(Sonnet.row(aws,table).get(marker))) return;
        var identity=Invitations.identity(aws,owner);
        require(Boolean.TRUE.equals(identity.get("VerifiedForSendingStatus")) && Invitations.tagged(identity));
        String title=verified?"Sonnet is ready in Gee Chat DEV":"DEV Sonnet check needs attention";
        String body=verified?
            "The DEV chatbot generated a verified fictional reply using Sonnet in Canada. Open Gee Chat DEV, choose Sonnet and pick a library example. Allow a minute between turns. Only fixed fictional prompts use Sonnet. Production is unchanged.":
            "The AWS check could not complete. Automatic checks will continue every 30 minutes. Review the project-g-fixture-sonnet-watch log group in Canada Central. No action was taken in production.";
        Invitations.deliver(aws,owner,title,body,false);
        aws.call("dynamodb","UpdateItem",map("TableName",table,"Key",attributes(map("pk",Sonnet.ACTIVATION)),
            "UpdateExpression","SET "+marker+" = :ok","ExpressionAttributeValues",attributes(map(":ok",true))));
    }
    static String run(Aws aws,String table,String owner) {
        String state;
        try { state=progress(aws,table,epoch()); }
        catch(RuntimeException e) { notice(aws,table,owner,false); throw e; }
        if(state.equals("verified")) {
            notice(aws,table,owner,true);
            aws.call("events","DisableRule",map("Name",NAME));
        }
        return state;
    }
    public Map<String,Object> handleRequest(Map<String,Object> event) {
        String table=FictionalChat.environment(NAME);
        var aws=new Aws(null,REGION,38);
        String owner=System.getenv("OWNER");
        return handle(aws,table,owner,event);
    }
    Map<String,Object> handle(Aws aws,String table,String owner,Map<String,Object> event) {
        require(event.equals(Map.of("operation","check-dev-quota")) || event.equals(Map.of("operation","preflight")));
        try {
            if(event.get("operation").equals("preflight")) {
                Sonnet.row(aws,table);
                var ready=Sonnet.readiness(aws);
                Sonnet.control(aws,"/logging/modelinvocations");
                return map("state",ready.get("state"),"quota",ready.get("quota"),"mail",Invitations.identity(aws,owner).get("VerifiedForSendingStatus"));
            }
            return map("state",run(aws,table,owner));
        } catch(RuntimeException e) { throw new IllegalStateException("DEV activation deferred"); }
    }
}
