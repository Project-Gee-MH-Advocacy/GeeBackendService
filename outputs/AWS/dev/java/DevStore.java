import java.io.*;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

/** DynamoDB transactions and version-specific encrypted object reads. */
class DevStore extends Dev {
    final Aws aws;
    final String table,bucket,key;
    final Map<String,String> queues;
    DevStore(Aws aws,String table,String bucket,String key,Map<String,String> queues) {
        this.aws=aws; this.table=table; this.bucket=bucket; this.key=key; this.queues=Map.copyOf(queues);
        require(table.startsWith("project-g-synthetic-dev-Records-") && BUCKET.equals(bucket)
            && key.startsWith("arn:aws:kms:"+REGION+":"+ACCOUNT+":key/"));
    }
    static DevStore configure() { return configure(local()); }
    static DevStore configure(Aws aws) {
        var out=outputs(aws,"project-g-synthetic-dev");
        var queues=new HashMap<String,String>();
        for(String kind:TYPES) queues.put(kind,str(out,Character.toUpperCase(kind.charAt(0))+kind.substring(1)+"Queue"));
        return new DevStore(aws,str(out,"Records"),str(out,"Bucket"),str(out,"ObjectsKey"),queues);
    }
    static DevStore lambda() {
        require(REGION.equals(System.getenv("AWS_REGION")));
        return new DevStore(new Aws(null,REGION,20),System.getenv("TABLE"),System.getenv("BUCKET"),System.getenv("KEY"),Map.of());
    }
    String tableArn() { return "arn:aws:dynamodb:"+REGION+":"+ACCOUNT+":table/"+table; }
    Map<String,Object> db(String action,Map<String,?> args) { return aws.call("dynamodb",action,args); }
    Map<String,Object> get(String id) {
        return item(db("GetItem",map("TableName",table,"Key",attributes(map("id",id)),"ConsistentRead",true)).get("Item"));
    }
    void insert(Map<String,?> row) {
        db("PutItem",map("TableName",table,"Item",attributes(row),"ConditionExpression","attribute_not_exists(id)"));
    }
    private Map<String,Object> updateArgs(String id,String set,String guard,Map<String,?> names,Map<String,?> values) {
        return map("TableName",table,"Key",attributes(map("id",id)),"UpdateExpression","SET "+set,
            "ConditionExpression",guard,"ExpressionAttributeNames",names,"ExpressionAttributeValues",attributes(values));
    }
    void update(String id,String set,String guard,Map<String,?> names,Map<String,?> values) {
        db("UpdateItem",updateArgs(id,set,guard,names,values));
    }
    void save(Map<String,Object> row,Map<String,Object> current,boolean initial) {
        var put=map("TableName",table,"Item",attributes(row),"ConditionExpression","attribute_not_exists(id)");
        Map<String,Object> other;
        if(initial) {
            other=map("Update",updateArgs(str(current,"id"),"#s=:a, asset=:id","#s=:r AND #v=:v",
                map("#s","status","#v","version"),map(":a","APPROVED",":id",row.get("id"),":r","REVIEW",":v",current.get("version"))));
        } else {
            put.put("ConditionExpression","seq=:prior AND #desk=:d");
            put.put("ExpressionAttributeNames",map("#desk","desk"));
            put.put("ExpressionAttributeValues",attributes(map(":prior",current.get("seq"),":d",current.get("desk"))));
            var history=new LinkedHashMap<>(current);
            history.put("id",row.get("id")+"#"+current.get("seq")); history.put("status","HISTORY");
            history.remove("timeline");
            other=map("Put",map("TableName",table,"Item",attributes(history),"ConditionExpression","attribute_not_exists(id)"));
        }
        db("TransactWriteItems",map("TransactItems",List.of(map("Put",put),other)));
    }
    List<Map<String,Object>> scan(String tableName,String desk) {
        var args=map("TableName",tableName,"ConsistentRead",true);
        if(desk!=null) args.putAll(map("FilterExpression","#desk=:d","ExpressionAttributeNames",map("#desk","desk"),
            "ExpressionAttributeValues",attributes(map(":d",desk))));
        var result=new ArrayList<Map<String,Object>>();
        while(true) {
            var data=db("Scan",args);
            for(var raw:rows(data.get("Items"))) result.add(item(raw));
            if(!data.containsKey("LastEvaluatedKey") || obj(data,"LastEvaluatedKey").isEmpty()) return result;
            args.put("ExclusiveStartKey",data.get("LastEvaluatedKey"));
        }
    }
    List<Map<String,Object>> timeline() {
        var args=map("TableName",table,"IndexName","Timeline","KeyConditionExpression","timeline=:t",
            "ExpressionAttributeValues",attributes(map(":t","approved")),"ProjectionExpression","id");
        var result=new ArrayList<Map<String,Object>>();
        while(true) {
            var page=db("Query",args);
            var hits=rows(page.get("Items"));
            for(int i=0;i<hits.size();i+=100) {
                var query=map(table,map("Keys",hits.subList(i,Math.min(i+100,hits.size())),"ConsistentRead",true));
                for(int retry=0; !query.isEmpty() && retry<4; retry++) {
                    var batch=db("BatchGetItem",map("RequestItems",query));
                    for(var raw:rows(obj(batch,"Responses").get(table))) result.add(item(raw));
                    query=obj(batch.getOrDefault("UnprocessedKeys",Map.of()));
                    if(!query.isEmpty()) try { Thread.sleep(100L<<retry); }
                    catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                }
                require(query.isEmpty());
            }
            if(!page.containsKey("LastEvaluatedKey") || obj(page,"LastEvaluatedKey").isEmpty()) return result;
            args.put("ExclusiveStartKey",page.get("LastEvaluatedKey"));
        }
    }
    void enqueue(String kind,Map<String,?> message) {
        String url=queues.get(kind);
        require(url!=null && url.startsWith("https://sqs."+REGION+".amazonaws.com/"+ACCOUNT+"/"));
        aws.call("sqs","SendMessage",map("QueueUrl",url,"MessageBody",Json.stringify(message)));
    }
    private String path(String keyName) {
        require(keyName.matches("[a-zA-Z0-9/._-]+") && !keyName.contains(".."));
        return "/"+bucket+"/"+keyName;
    }
    private void verify(Aws.Response response) {
        require("aws:kms".equals(response.header("x-amz-server-side-encryption")) &&
            key.equals(response.header("x-amz-server-side-encryption-aws-kms-key-id")));
        String version=response.header("x-amz-version-id");
        require(version!=null && !version.isBlank() && !version.equals("null"));
    }
    String put(String keyName,byte[] content) {
        String checksum=Base64.getEncoder().encodeToString(HexFormat.of().parseHex(digest(content)));
        var reply=aws.exchange("s3","PUT",path(keyName),Map.of(),Map.of("x-amz-server-side-encryption","aws:kms",
            "x-amz-server-side-encryption-aws-kms-key-id",key,"x-amz-checksum-sha256",checksum),content);
        verify(reply);
        return reply.header("x-amz-version-id");
    }
    byte[] read(String keyName,String version) {
        var result=aws.exchange("s3","GET",path(keyName),version==null?Map.of():Map.of("versionId",version),Map.of(),new byte[0]);
        verify(result);
        require((version==null || version.equals(result.header("x-amz-version-id"))) && result.body().length<=Media.PART);
        return result.body();
    }
    String scanStatus(String id,String version) {
        byte[] data=aws.request("s3","GET",path("intake/"+id),Map.of("versionId",version,"tagging",""),Map.of(),new byte[0]);
        try {
            var factory=DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
            factory.setExpandEntityReferences(false);
            var tags=factory.newDocumentBuilder().parse(new ByteArrayInputStream(data)).getElementsByTagName("Tag");
            for(int i=0;i<tags.getLength();i++) {
                var tag=(Element)tags.item(i);
                if("GuardDutyMalwareScanStatus".equals(tag.getElementsByTagName("Key").item(0).getTextContent()))
                    return tag.getElementsByTagName("Value").item(0).getTextContent();
            }
            return "";
        } catch(Exception e) { throw new IllegalStateException("Invalid scan result"); }
    }
    byte[] original(Map<String,?> record) {
        String id=(String)(record.containsKey("job")?record.get("job"):record.get("id")), version=str(record,"version");
        require("NO_THREATS_FOUND".equals(scanStatus(id,version)));
        byte[] data=read("intake/"+id,version);
        require(Media.FIXTURES.containsKey(record.get("sha")) && digest(data).equals(record.get("sha")));
        return data;
    }
}
