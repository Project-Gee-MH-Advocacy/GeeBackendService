import java.io.*;
import java.util.*;

/** Version-pinned Lambda. The caller supplies two page keys, never infrastructure changes. */
public final class PageSwitch extends ReleaseSupport {
    private static final Set<String> FIELDS = Set.of("stack_id","previous_key","page_key","token");

    public Map<String,Object> handleRequest(Map<String,Object> input) throws IOException {
        String templateHash = readTemplateHash(PageSwitch.class.getResourceAsStream("/site.sha256"));
        return switchPage(input, System.getenv(), templateHash, new ReleaseCloud(new Aws(null,ReleaseCloud.REGION,8)));
    }
    static String readTemplateHash(InputStream resource) throws IOException {
        try (var in = Objects.requireNonNull(resource)) {
            return text(in.readAllBytes()).strip();
        }
    }
    static Map<String,Object> switchPage(Map<String,Object> input, Map<String,String> env,
                                         String templateHash, ReleaseCloud cloud) {
        String id = env.get("PATIENT_STACK"), bucket = env.get("BUCKET"), kms = env.get("KEY_ARN");
        require(env.getOrDefault("AWS_LAMBDA_FUNCTION_VERSION","").matches("[1-9][0-9]*")
                && input.keySet().equals(FIELDS) && input.values().stream().allMatch(String.class::isInstance)
                && id.equals(input.get("stack_id")), "Unexpected request.");
        String previous = string(input.get("previous_key")), key = string(input.get("page_key")), token = string(input.get("token"));
        require(pageKeyValid(previous) && pageKeyValid(key) && !previous.equals(key)
                && token.matches("GeeWeb-[0-9a-f]{32}(-restore)?"), "Invalid transaction.");
        var before = cloud.stack(id);
        var params = before.params();
        require(before.id().equals(id) && before.role().equals(env.get("STACK_ROLE"))
                && previous.equals(params.get("PageKey"))
                && bucket.equals(params.get("Website")) && kms.equals(params.get("KeyArn"))
                && reviewed(params, cloud.template(id), templateHash), "Page stack changed.");
        var page = cloud.get(bucket,key,env.get("OWNER"));
        ReleaseCloud.verifyObject(page, "text/html", kms);
        require(pageKey(page.body()).equals(key) && before.equals(cloud.stack(id)), "Page or stack changed.");
        cloud.updatePage(id,key,token,params.keySet());
        return Map.of("accepted",true,"stack_id",id,"token",token);
    }

    private static boolean reviewed(Map<String,String> params, String deployed, String packaged) {
        return ReleaseCloud.reviewedSite(params.keySet(),digest(bytes(deployed)),packaged);
    }
}
