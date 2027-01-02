import java.io.*;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;

/** AWS calls limited to the website release and the versioned page switcher. */
class ReleaseCloud extends ReleaseSupport {
    static final String REGION = "ca-central-1";
    static final String ACCOUNT_HASH = "26c6b6bc68e2e1d11756f624f0e2da6e30f8d100141bd807142694427da4aa0f";
    static final String PATIENT = "project-gee-com-web", FOUNDER = "project-g-regional-prod", ANSWERS = "project-gee-com-answers";
    static final Set<String> PARAMETERS = Set.of("Website","KeyArn","PageKey","AnswerGatewayArn","Daily","Visitors",
            "RuntimeBucket","RuntimeKey","RuntimeVersion");
    static final Set<String> INLINE = Set.of("Website","KeyArn","PageKey","AnswerGatewayArn","Daily","Visitors");
    // Original template of the deployed inline handler. Never accept another template on shape alone.
    static final String INLINE_HASH = "0ab714750f779e414c2f0a3125e7b6d8f41522f465cd1d7902e204c13081dae8";
    static boolean reviewedSite(Set<String> keys, String deployed, String packaged) {
        return (keys.equals(INLINE) && INLINE_HASH.equals(deployed))
                || (keys.equals(PARAMETERS) && packaged.equals(deployed));
    }
    private static final Set<String> SHIELD = Set.of("BlockPublicAcls","IgnorePublicAcls","BlockPublicPolicy","RestrictPublicBuckets");
    private final Aws aws;

    ReleaseCloud(Aws aws) { this.aws = aws; }

    String account() {
        return verifyAccount(string(aws.call("sts","GetCallerIdentity",Map.of()).get("Account")),ACCOUNT_HASH);
    }
    static String verifyAccount(String id, String expectedHash) {
        require(id.matches("[0-9]{12}") && digest(bytes(id)).equals(expectedHash), "Unexpected AWS account.");
        return id;
    }

    record Stack(String id, String stamp, String role, Map<String,String> params, Map<String,String> outputs) {
        Stack updated(String key, String updatedAt) {
            var changed = new TreeMap<>(params);
            changed.put("PageKey",key);
            return new Stack(id,updatedAt,role,Map.copyOf(changed),outputs);
        }
    }

    static Map<String,String> fields(Object items, String kind) {
        var out = new TreeMap<String,String>();
        if (items != null) for (var entry : list(items)) {
            var row = object(entry);
            require(out.put(string(row.get(kind+"Key")), string(row.get(kind+"Value"))) == null,
                    "Duplicate stack parameter or output.");
        }
        return Map.copyOf(out);
    }

    Map<?,?> describe(String name) {
        var stacks = list(aws.call("cloudformation","DescribeStacks",Map.of("StackName",name)).get("Stacks"));
        require(stacks.size() == 1, "Unexpected stack selection.");
        return object(stacks.getFirst());
    }
    Stack stack(String name) {
        var row = describe(name);
        require(Set.of("CREATE_COMPLETE","UPDATE_COMPLETE").contains(row.get("StackStatus")), "Stack is not ready.");
        String role = row.get("RoleARN") == null ? "" : string(row.get("RoleARN"));
        return new Stack(string(row.get("StackId")), string(row.containsKey("LastUpdatedTime")
                ? row.get("LastUpdatedTime") : row.get("CreationTime")), role,
                fields(row.get("Parameters"),"Parameter"),fields(row.get("Outputs"),"Output"));
    }
    String template(String id) {
        return string(aws.call("cloudformation","GetTemplate",Map.of("StackName",id,"TemplateStage","Original")).get("TemplateBody"));
    }
    void updatePage(String id, String key, String token, Set<String> parameters) {
        var changes = new ArrayList<Map<String,Object>>();
        for (String name : new TreeSet<>(parameters)) {
            changes.add(name.equals("PageKey") ? Map.of("ParameterKey",name,"ParameterValue",key)
                    : Map.of("ParameterKey",name,"UsePreviousValue",true));
        }
        var result = aws.call("cloudformation","UpdateStack",Map.of("StackName",id,"UsePreviousTemplate",true,
                "Parameters",changes,"Capabilities",List.of("CAPABILITY_IAM"),"ClientRequestToken",token));
        require(id.equals(result.get("StackId")), "Unexpected stack update.");
    }
    void await(String id) throws InterruptedException {
        for (int i=0; i<150; i++) {
            String status = string(describe(id).get("StackStatus"));
            if (status.equals("UPDATE_COMPLETE")) return;
            require(status.equals("UPDATE_IN_PROGRESS") || status.equals("UPDATE_COMPLETE_CLEANUP_IN_PROGRESS"),
                    "Page switch was not accepted.");
            pause();
        }
        throw new Refused("Page switch did not complete.");
    }
    void pause() throws InterruptedException { Thread.sleep(5000); }
    String latestToken(String id) {
        var result = aws.call("cloudformation","DescribeStackEvents", Map.of("StackName",id));
        for (var item : list(result.get("StackEvents"))) {
            var e = object(item);
            if (id.equals(e.get("PhysicalResourceId")) && "AWS::CloudFormation::Stack".equals(e.get("ResourceType"))
                    && "UPDATE_COMPLETE".equals(e.get("ResourceStatus")))
                return string(e.get("ClientRequestToken"));
        }
        throw new Refused("Page switch ownership could not be verified.");
    }
    Aws.Response invoke(String arn, Map<String,String> request) {
        return aws.exchange("lambda","POST","/2015-03-31/functions/"+arn+"/invocations", Map.of(),
                Map.of("x-amz-invocation-type","RequestResponse","content-type","application/json"), bytes(Json.stringify(request)));
    }

    private Map<String,String> controls(String bucket, String owner, String key) throws Exception {
        byte[] xml = aws.request("s3","GET","/"+bucket, Map.of(key,""),
                Map.of("x-amz-expected-bucket-owner",owner),new byte[0]);
        var factory = DocumentBuilderFactory.newNSInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        var doc = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
        var fields = new TreeMap<String,String>();
        for (var node=doc.getDocumentElement().getFirstChild(); node!=null; node=node.getNextSibling()) {
            if (node instanceof org.w3c.dom.Element e)
                require(fields.put(e.getLocalName(),e.getTextContent()) == null,"Duplicate storage control.");
        }
        return fields;
    }
    void storage(String bucket, String owner) throws Exception {
        var settings = controls(bucket,owner,"publicAccessBlock");
        require(settings.keySet().equals(SHIELD) && settings.values().stream().allMatch("true"::equals)
                && "Enabled".equals(controls(bucket,owner,"versioning").get("Status")),
                "Storage requires versioning and all public access blocks.");
    }
    Aws.Response get(String bucket, String key, String owner) {
        return aws.exchange("s3","GET","/"+bucket+"/"+key,Map.of(),Map.of("x-amz-expected-bucket-owner",owner),new byte[0]);
    }
    static void verifyObject(Aws.Response r, String mime, String kms) {
        String version = r.header("x-amz-version-id"), type = r.header("content-type");
        require(r.status()==200 && r.body().length > 0 && r.body().length <= 6_000_000
                && Integer.toString(r.body().length).equals(r.header("content-length"))
                && "aws:kms".equals(r.header("x-amz-server-side-encryption"))
                && kms.equals(r.header("x-amz-server-side-encryption-aws-kms-key-id"))
                && version!=null && !version.isBlank() && !version.equals("null") && r.header("content-encoding")==null
                && type!=null && type.split(";",2)[0].equals(mime), "Unexpected website object.");
    }

    // Only a conditional create may return null for 412. Every such response is followed by a byte-for-byte readback.
    String put(String bucket, String key, String owner, byte[] bytes, Map<String,String> headers, String kms, String etag) {
        var h = new TreeMap<>(headers);
        h.put("x-amz-expected-bucket-owner",owner);
        h.put("x-amz-checksum-sha256",Base64.getEncoder().encodeToString(hash(bytes)));
        h.put("x-amz-server-side-encryption",kms == null ? "AES256" : "aws:kms");
        if (kms != null) h.put("x-amz-server-side-encryption-aws-kms-key-id",kms);
        if (etag == null) h.put("if-none-match","*");
        else h.put("if-match",etag);
        try {
            var response = aws.exchange("s3","PUT","/"+bucket+"/"+key, Map.of(),h,bytes);
            String version = response.header("x-amz-version-id");
            require(kms==null || (version!=null && !version.isBlank() && !version.equals("null")), "Missing object version.");
            return version;
        } catch (Aws.Failure fail) {
            if (etag==null && fail.status==412) return null;
            throw fail;
        }
    }
}
