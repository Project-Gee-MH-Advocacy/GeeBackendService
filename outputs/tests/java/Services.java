/** Keep the default test suites offline. The live tools are opt-in, named commands. */
public final class Services {
    public static void main(String[] args) throws Exception {
        if(args.length==0) throw new IllegalArgumentException("Choose a service check.");
        switch(args[0].split("[.]",2)[0]) {
            case "all" -> {
                IdentityTools.test();
                AuthTests.main(args);
                AwsTransportTests.main(args);
                LoginBoundaryTests.main(args);
                PageRequestTests.main(args);
                SummaryBoundaryTests.main(args);
                WidgetReportTests.main(args);
                DevTests.main(args);
                ChatTests.main(new String[]{"test_advocacy"});
                ChatTests.main(new String[]{"chat_dev","--policy-ci"});
                DevChatTests.main(new String[0]);
                DevDataTests.main(new String[0]);
                DevDrillTests.main(new String[0]);
                DevMediaTests.main(new String[0]);
                DevOperatorTests.main(new String[0]);
                DevPackagingTests.main(new String[0]);
                DevVoiceTests.main(new String[0]);
                DevWatchTests.main(new String[0]);
            }
            case "test_member_auth","login_broker" -> AuthTests.main(args);
            case "identity","identity_bridge","build_identity","verify_identity","cognito_live" -> IdentityTools.main(args);
            case "dev_batch","dev_records","dev_operations","dev_speech","integration","sonnet","vault_restore","recovery","deploy_sonnet_watch" -> DevCommand.main(args);
            case "dev_mail","dev_sonnet","processing","test_sonnet_watch" -> DevTests.main(args);
            case "test_advocacy","chat_dev","chat","open_advocacy","source_review","site_frame" -> ChatTests.main(args);
            case "site","public_routes","public_resources","public_telemetry","advocacy_web","advocacy_guests",
                 "advocacy_traffic","advocacy_trends","web" -> PublicTests.main(args);
            default -> throw new IllegalArgumentException("Unknown service command.");
        }
    }
}
