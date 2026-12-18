/*
 *  Copyright (c) 2025 WSO2 LLC. (http://www.wso2.com).
 *
 *  WSO2 LLC. licenses this file to you under the Apache License,
 *  Version 2.0 (the "License"); you may not use this file except
 *  in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS
 *  OF ANY KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */

package io.ballerina.stdlib.log.compiler.staticcodeanalyzer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.ballerina.projects.Project;
import io.ballerina.projects.ProjectEnvironmentBuilder;
import io.ballerina.projects.directory.BuildProject;
import io.ballerina.projects.environment.Environment;
import io.ballerina.projects.environment.EnvironmentBuilder;
import io.ballerina.scan.Issue;
import io.ballerina.scan.Rule;
import io.ballerina.scan.Source;
import io.ballerina.scan.test.Assertions;
import io.ballerina.scan.test.TestOptions;
import io.ballerina.scan.test.TestRunner;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;

import static io.ballerina.scan.RuleKind.VULNERABILITY;
import static java.nio.charset.StandardCharsets.UTF_8;

public class StaticCodeAnalyzerTest {
    private static final Path RESOURCE_PACKAGES_DIRECTORY = Paths
            .get("src", "test", "resources", "static_code_analyzer", "ballerina_packages").toAbsolutePath();
    private static final Path EXPECTED_OUTPUT_DIRECTORY = Paths
            .get("src", "test", "resources", "static_code_analyzer", "expected_output").toAbsolutePath();
    private static final Path JSON_RULES_FILE_PATH = Paths
            .get("../", "compiler-plugin", "src", "main", "resources", "rules.json").toAbsolutePath();
    private static final Path DISTRIBUTION_PATH = Paths.get("../", "target", "ballerina-runtime");
    private static final String MODULE_BALLERINA_LOG = "module-ballerina-log";

    @Test
    public void validateRulesJson() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode rulesNode = mapper.readTree(Files.readString(JSON_RULES_FILE_PATH));
        Assert.assertTrue(rulesNode.isArray());
        Assert.assertEquals(rulesNode.size(), LogRule.values().length);
        for (LogRule rule : LogRule.values()) {
            JsonNode ruleNode = findRuleNode(rulesNode, rule.getId());
            Assert.assertNotNull(ruleNode, "Rule with id " + rule.getId() + " not found in rules.json");
            Assert.assertEquals(ruleNode.path("kind").asText(), VULNERABILITY.name());
            for (String field : List.of("name", "description", "message", "hint", "remediationEffort")) {
                Assert.assertFalse(ruleNode.path(field).asText().isBlank(),
                        "Rule " + rule.getId() + " is missing a " + field);
            }
            Assert.assertFalse(ruleNode.path("severity").asText().isBlank(),
                    "Rule " + rule.getId() + " is missing a severity");
            Assert.assertFalse(ruleNode.path("fullDescription").asText().isBlank(),
                    "Rule " + rule.getId() + " is missing a fullDescription");
            Assert.assertTrue(ruleNode.path("tags").isArray() && !ruleNode.path("tags").isEmpty(),
                    "Rule " + rule.getId() + " is missing tags");
            Assert.assertTrue(ruleNode.path("standards").path("cwe").isArray()
                            && !ruleNode.path("standards").path("cwe").isEmpty(),
                    "Rule " + rule.getId() + " is missing CWE standards");
        }
    }

    private JsonNode findRuleNode(JsonNode rulesNode, int id) {
        for (JsonNode ruleNode : rulesNode) {
            if (ruleNode.path("id").asInt() == id) {
                return ruleNode;
            }
        }
        return null;
    }

    @Test
    public void testStaticCodeRulesWithAPI() throws IOException {
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        PrintStream printStream = new PrintStream(console, true, UTF_8);

        for (LogRule rule : LogRule.values()) {
            testIndividualRule(rule, console, printStream);
        }
    }

    private void testIndividualRule(LogRule rule, ByteArrayOutputStream console, PrintStream printStream)
            throws IOException {
        String targetPackageName = "rule" + rule.getId();
        Path targetPackagePath = RESOURCE_PACKAGES_DIRECTORY.resolve(targetPackageName);

        TestRunner testRunner = setupTestRunner(targetPackagePath, printStream);
        testRunner.performScan();

        validateRules(testRunner.getRules(), new ObjectMapper().readTree(Files.readString(JSON_RULES_FILE_PATH)));
        validateIssues(rule, testRunner.getIssues());
        validateOutput(console, targetPackageName);

        console.reset();
    }

    private TestRunner setupTestRunner(Path targetPackagePath, PrintStream printStream) throws IOException {
        lockDependencies(targetPackagePath);
        Project project = BuildProject.load(getEnvironmentBuilder(), targetPackagePath);
        TestOptions options = TestOptions.builder(project).setOutputStream(printStream).build();
        return new TestRunner(options);
    }

    // The scan tool refuses a package whose dependencies are not locked in Dependencies.toml
    private static void lockDependencies(Path packagePath) throws IOException {
        Files.deleteIfExists(packagePath.resolve("Dependencies.toml"));
        Project project = BuildProject.load(getEnvironmentBuilder(), packagePath);
        project.currentPackage().getResolution();
        project.save();
    }

    private void validateRules(List<Rule> rules, JsonNode rulesNode) {
        for (LogRule rule : LogRule.values()) {
            JsonNode ruleNode = findRuleNode(rulesNode, rule.getId());
            Assert.assertNotNull(ruleNode, "Rule with id " + rule.getId() + " not found in rules.json");
            Assertions.assertRule(rules, "ballerina/log:" + rule.getId(), ruleNode.path("description").asText(),
                    VULNERABILITY);
        }
    }

    private void validateIssues(LogRule rule, List<Issue> issues) {
        int index;
        switch (rule) {
            case AVOID_LOGGING_CONFIGURABLE_VARIABLES:
                index = 0;
                Assert.assertEquals(issues.size(), 14);
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        20, 20, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        21, 21, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        22, 22, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        23, 23, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        24, 24, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        25, 25, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        25, 25, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        26, 26, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        26, 26, Source.BUILT_IN);
                // printDebug was not analyzed by the pre-migration call-statement hook
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        35, 35, Source.BUILT_IN);
                // A chained concatenation ("a" + b + c): both operands of the outer "+" are now unwound,
                // where the pre-migration rule only ever inspected one level of a BinaryExpressionNode
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        41, 41, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        41, 41, Source.BUILT_IN);
                // A named argument holding a template expression: the pre-migration rule only unwound
                // templates and concatenations in positional arguments, not named ones
                Assertions.assertIssue(issues, index++, "ballerina/log:1", "main.bal",
                        46, 46, Source.BUILT_IN);
                // A comment after the argument is not quoted with it
                Assertions.assertIssue(issues, index, "ballerina/log:1", "main.bal",
                        51, 51, Source.BUILT_IN);
                break;
            case AVOID_WORLD_WRITABLE_LOG_DESTINATION:
                index = 0;
                Assert.assertEquals(issues.size(), 10);
                Assertions.assertIssue(issues, index++, "ballerina/log:2", "main.bal",
                        22, 22, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:2", "main.bal",
                        27, 27, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:2", "main.bal",
                        32, 32, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:2", "main.bal",
                        41, 41, Source.BUILT_IN);
                Assertions.assertIssue(issues, index++, "ballerina/log:2", "main.bal",
                        48, 48, Source.BUILT_IN);
                // A Windows path written with the escaping Ballerina requires for a backslash
                Assertions.assertIssue(issues, index++, "ballerina/log:2", "main.bal",
                        87, 87, Source.BUILT_IN);
                // A concatenation with an explicit separator still lands inside the directory
                Assertions.assertIssue(issues, index++, "ballerina/log:2", "main.bal",
                        97, 97, Source.BUILT_IN);
                // The path is longer than the scan tool quotes, so the issue gets the text of the rule
                Assertions.assertIssue(issues, index++, "ballerina/log:2", "main.bal",
                        102, 102, Source.BUILT_IN);
                // The same module imported under an alias, resolved through the semantic model rather than
                // matched on the prefix as written
                Assertions.assertIssue(issues, index++, "ballerina/log:2", "named_and_aliased.bal",
                        21, 21, Source.BUILT_IN);
                // The path supplied by name after the write option, which a positional lookup counting named
                // arguments would have read as the option
                Assertions.assertIssue(issues, index, "ballerina/log:2", "named_and_aliased.bal",
                        26, 26, Source.BUILT_IN);
                break;
            default:
                Assert.fail("Unhandled rule in validateIssues: " + rule);
                break;
        }
    }

    private void validateOutput(ByteArrayOutputStream console, String targetPackageName) throws IOException {
        String output = console.toString(UTF_8);
        String jsonOutput = extractJson(output);
        String expectedOutput = Files.readString(EXPECTED_OUTPUT_DIRECTORY.resolve(targetPackageName + ".json"));
        assertJsonEqual(jsonOutput, expectedOutput);
    }

    private static ProjectEnvironmentBuilder getEnvironmentBuilder() {
        Environment environment = EnvironmentBuilder.getBuilder().setBallerinaHome(DISTRIBUTION_PATH).build();
        return ProjectEnvironmentBuilder.getBuilder(environment);
    }

    private String extractJson(String consoleOutput) {
        int startIndex = consoleOutput.indexOf("[");
        int endIndex = consoleOutput.lastIndexOf("]");
        if (startIndex == -1 || endIndex == -1) {
            return "";
        }
        return consoleOutput.substring(startIndex, endIndex + 1);
    }

    private void assertJsonEqual(String actual, String expected) {
        Assert.assertEquals(normalizeString(actual), normalizeString(expected));
    }

    private static String normalizeString(String json) {
        try {
            ObjectMapper mapper = new ObjectMapper().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
            JsonNode node = mapper.readTree(json);
            String normalizedJson = mapper.writeValueAsString(node)
                    .replaceAll(":\"[^\"]*" + MODULE_BALLERINA_LOG, ":\"" + MODULE_BALLERINA_LOG);
            return isWindows() ? normalizedJson.replace("/", "\\\\") : normalizedJson;
        } catch (Exception ignore) {
            return json;
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase(Locale.ENGLISH).startsWith("windows");
    }
}
