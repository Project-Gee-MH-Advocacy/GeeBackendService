public final class DevServicesShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("dev/services.sh")) {
            f.contains(f.run(1), "Choose an authorized checkout");
            f.env.put("GEE_SOURCE", f.file("private checkout").toString());
            f.env.put("AWS_PROFILE", "fixture");
            f.env.put("AWS_CONFIG_FILE", "fixture");
            f.env.put("AWS_SHARED_CREDENTIALS_FILE", "fixture");
            f.write("private checkout/AWS/gee-com/build.sh", """
                    echo "build $* $AWS_PROFILE $AWS_CONFIG_FILE $AWS_SHARED_CREDENTIALS_FILE $AWS_DEFAULT_REGION $AWS_EC2_METADATA_DISABLED" >> calls
                    """);
            f.fake("node", "echo \"node $*\" >> calls");
            f.write("private checkout/tests/services.sh", "echo \"services $*\" >> calls\n");
            f.run(0);
            f.same("build test  /dev/null /dev/null ca-central-1 true\nnode tests/flows.cjs\nservices all\nservices web\n",
                    f.read("private checkout/calls"));
        }
    }
}
