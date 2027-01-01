public final class DevPersonalStackShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("dev/personal/stack.sh")) {
            f.copy("dev/personal/env.sh", "dev/personal/guard.mjs", "dev/template.json", "dev/simulator/index.js");
            f.env.put("GEE_AWS_PROFILE", "personal-demo");
            f.env.put("GEE_SANDBOX", "demo");
            f.env.put("GEE_AWS_ACCOUNT", "123456789012");
            f.fake("aws", """
                    if [[ "$1" == --version ]]; then echo aws-cli/2.0; exit 0; fi
                    echo "$*" >> calls
                    shift 7
                    case "$1 $2" in
                      'sts get-caller-identity') echo '{"Account":"123456789012","Arn":"arn:aws:iam::123456789012:user/demo","UserId":"TEST"}' ;;
                      'cloudformation describe-stacks')
                        echo 'An error occurred (ValidationError) when calling the DescribeStacks operation: Stack with id gee-personal-demo does not exist' >&2
                        exit 254 ;;
                      *) exit 8 ;;
                    esac
                    """);
            f.contains(f.run(1, "destroy"), "Set GEE_CONFIRM_DESTROY=gee-personal-demo");
            f.absent("calls");
            String plan = f.run(0, "plan");
            f.contains(plan, "gee-personal-demo in ca-central-1 (personal-demo, account ending 9012)");
            f.contains(plan, "Would create a private simulator");
            String prefix = "--profile personal-demo --region ca-central-1 --no-cli-pager --output json ";
            f.same(prefix + "sts get-caller-identity\n" + prefix +
                    "cloudformation describe-stacks --stack-name gee-personal-demo\n", f.read("calls"));
        }
    }
}
