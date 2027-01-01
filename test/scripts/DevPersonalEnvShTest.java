public final class DevPersonalEnvShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("dev/personal/env.sh")) {
            String[] cleared = {"AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN", "AWS_SECURITY_TOKEN",
                    "AWS_ROLE_ARN", "AWS_WEB_IDENTITY_TOKEN_FILE", "AWS_ROLE_SESSION_NAME", "AWS_CONTAINER_CREDENTIALS_FULL_URI",
                    "AWS_CONTAINER_CREDENTIALS_RELATIVE_URI", "AWS_CONTAINER_AUTHORIZATION_TOKEN", "AWS_CONTAINER_AUTHORIZATION_TOKEN_FILE",
                    "AWS_PROFILE", "AWS_DEFAULT_PROFILE", "AWS_REGION", "AWS_DEFAULT_REGION", "AWS_ENDPOINT_URL",
                    "AWS_ENDPOINT_URL_STS", "AWS_ENDPOINT_URL_CLOUDFORMATION", "AWS_ENDPOINT_URL_LAMBDA"};
            for (String name : cleared) f.env.put(name, "fixture");
            f.env.put("AWS_EC2_METADATA_DISABLED", "false");
            String values = f.source("""
                    gee_aws_env
                    for name in %s; do
                      if declare -p "$name" >/dev/null 2>&1; then echo "leaked $name"; fi
                    done
                    bash -uc 'echo "$AWS_EC2_METADATA_DISABLED $AWS_IGNORE_CONFIGURED_ENDPOINT_URLS $AWS_CLI_AUTO_PROMPT $AWS_RETRY_MODE $AWS_MAX_ATTEMPTS [$AWS_PAGER]"'
                    """.formatted(String.join(" ", cleared)));
            f.same("true true off standard 2 []\n", values);
        }
    }
}
