public final class OutputsTestsGeeContractContractShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/tests/gee_contract/contract.sh")) {
            f.copy("outputs/AWS/gee-com/ai/Json.java", "outputs/tests/gee_contract/TestGateway.java",
                    "outputs/tests/gee_contract/Gateway.java", "outputs/tests/gee_contract/Guards.java",
                    "outputs/tests/gee_contract/fixture.json", "outputs/tests/gee_contract/prompts");
            f.run(2, "unit", "--cloudwatch");
            f.contains(f.run(0, "unit"), "gateway tests and synthetic guard checks passed");
        }
    }
}
