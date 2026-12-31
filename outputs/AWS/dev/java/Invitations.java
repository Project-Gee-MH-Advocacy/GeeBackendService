import java.util.*;

/** All mail goes to the single verified and tagged DEV mailbox. */
final class Invitations extends Dev {
    static final String PATH="/v2/email/identities";
    static Map<String,Object> identity(Aws aws,String address) {
        require(address.matches("[^\\s/@]+@[^\\s/@]+"));
        return parse(aws.request("email","GET",PATH+"/"+address,Map.of(),Map.of(),new byte[0]));
    }
    static boolean tagged(Map<String,Object> identity) {
        return rows(identity.get("Tags")).contains(map("Key","ProjectGee","Value","SoleDevMailbox"));
    }
    static String owner(Aws aws) {
        String result=null,token=null;
        var seen=new HashSet<String>();
        do {
            var response=parse(aws.request("email","POST","/v2/email/list-identities",Map.of(),Map.of("content-type","application/json"),bytes(token==null?map():map("NextToken",token))));
            for(var row:rows(response.get("EmailIdentities"))) {
                if(!"EMAIL_ADDRESS".equals(row.get("IdentityType"))) continue;
                String addr=str(row,"IdentityName");
                var detail=identity(aws,addr);
                if(!tagged(detail)) continue;
                require(result==null && Boolean.TRUE.equals(detail.get("VerifiedForSendingStatus")));
                result=addr;
            }
            token=(String)response.get("NextToken");
            require(seen.add(token));
        } while(token!=null && !token.isEmpty());
        require(result!=null);
        return result;
    }
    static String deliver(Aws aws,String addr,String title,String body,boolean tag) {
        var data=map("FromEmailAddress",addr,"Destination",map("ToAddresses",List.of(addr)),
            "Content",map("Simple",map("Subject",map("Data","Project Gee | "+title),"Body",map("Text",map("Data",body)))));
        if(tag) data.put("EmailTags",List.of(map("Name","Environment","Value","ProjectGeeDEV")));
        return str(parse(aws.request("email","POST","/v2/email/outbound-emails",Map.of(),Map.of("content-type","application/json"),bytes(data))),"MessageId");
    }
    static String send(Aws aws,String alias,String password) {
        require(alias.matches("[a-z0-9._+-]+@example\\.invalid") && !"admin@example.invalid".equals(alias));
        require(password.matches("Aa1![A-Za-z0-9_-]{32}"));
        return deliver(aws,owner(aws),"Fictional DEV invitation","""
            Project Gee | DEV invitation

            This is a fictional account for testing. It cannot open the public site or real records.

            Invited test address: %s
            Temporary password: %s

            Use the separate DEV preview on the project Mac. Choose the role specified by the administrator, select Create account and enter the test address and access code supplied separately. After registration, sign in with the temporary password, set a unique password and enrol an authenticator. The invitation expires after 24 hours or when this disposable preview closes, whichever comes first.

            Keep this message private. If you did not request this test, ignore it.
            """.formatted(alias,password),true);
    }
}
