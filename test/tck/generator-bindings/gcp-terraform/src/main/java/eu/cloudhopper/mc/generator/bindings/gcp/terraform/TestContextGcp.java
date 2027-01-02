package eu.cloudhopper.mc.generator.bindings.gcp.terraform;

/*-
 * #%L
 * generator-bindings-gcp-terraform - a library from the "Cloudhopper" project.
 * 
 * Dukehoff GmbH designates this particular file as subject to the "Classpath"
 * exception as provided in the LICENSE-EXCEPTIONS file that accompanies this code.
 * %%
 * Copyright (C) 2024 - 2026 Dukehoff GmbH
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-3.0.html>.
 * #L%
 */
import eu.cloudhopper.mc.test.support.TerraformDataSources;
import eu.cloudhopper.mc.test.support.TerraformDeployer;
import eu.cloudhopper.mc.test.support.TerraformUtil;
import eu.cloudhopper.mc.test.tck.api.TestContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.api.gax.paging.Page;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.IdTokenCredentials;
import com.google.auth.oauth2.IdTokenProvider;
import com.google.cloud.logging.*;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import com.google.cloud.ServiceOptions;
import java.util.*;

public class TestContextGcp implements TestContext {

    /** The generated Terraform, target/deployment/&lt;generator&gt;. */
    protected final Path terraformDir;

    public TestContextGcp() {
        this("gcp-terraform");
    }

    /**
     * @param generatorId the target whose Terraform is deployed; gcp-cloudrun shares the data
     *                    resources and their outputs with gcp-terraform
     */
    protected TestContextGcp(String generatorId) {
        terraformDir = Path.of(System.getProperty("user.dir"), "target", "deployment", generatorId);
    }
    private final Set<String> usedFunctions = new HashSet<>();

    /**
     * The name prefix the TCK deploys with (var.cloudhopper_name_prefix), so that the generated
     * Terraform is tested with one; the functions, topics and buckets it creates carry it.
     */
    protected static final String NAME_PREFIX = System.getenv().getOrDefault("TF_VAR_cloudhopper_name_prefix", "tck-");

    @Override
    public void deployTestFunctions() {
        try {
            System.out.println("🌍 CWD (user.dir): " + System.getProperty("user.dir"));
            System.out.println("📁 Terraform dir: " + terraformDir.toAbsolutePath());
            createExistingResources();
            pushGatewayImage();
            beforeApply();
            TerraformDeployer deployer = new TerraformDeployer(terraformDir, terraformEnvironment());
            deployer.init();
            // the secret first: the generated access grant refers to it by name
            java.util.Map<String, String> secretOnly = new java.util.HashMap<>(terraformEnvironment());
            secretOnly.put("TF_CLI_ARGS_apply", "-parallelism=4 -target=google_secret_manager_secret_version.tck");
            new TerraformDeployer(terraformDir, secretOnly).apply();
            try {
                deployer.apply();
            } catch (RuntimeException e) {
                // GCP counts some creations per minute and project, e.g. service accounts (one per
                // identity): a second apply a minute later creates what the first could not
                System.out.println("⏳ terraform apply failed (" + e.getMessage() + "); applying again in 70 seconds");
                Thread.sleep(70_000);
                deployer.apply();
            }
            afterApply();
        } catch (Exception e) {
            throw new RuntimeException("Failed to deploy functions via Terraform", e);
        }
    }

    /**
     * Runs after the Terraform is applied: the API function of "ping" answers without a token.
     * The API Gateway, Firebase Hosting rewrites and browsers call the API functions that way;
     * the gateway's own tests do not show it where the gateway's service account may invoke
     * every function of the project.
     *
     * @throws Exception if the function does not answer
     */
    protected void afterApply() throws Exception {
        // built from the outputs, as a front proxy such as Firebase Hosting names the function
        String url = "https://" + TerraformUtil.getOutputString(terraformDir, "region") + "-"
                + ServiceOptions.getDefaultProjectId() + ".cloudfunctions.net/"
                + TerraformUtil.getOutputString(terraformDir, "ping_function_name") + "/pingpong";
        HttpResponse<String> response = null;
        // a new IAM binding takes up to a few minutes to apply
        for (int attempt = 1; attempt <= 12; attempt++) {
            response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                System.out.println("🔓 The API function answers without a token: " + url);
                return;
            }
            Thread.sleep(15_000);
        }
        throw new IllegalStateException("The API function " + url + " answers " + response.statusCode()
                + " without a token: " + response.body());
    }

    /**
     * Runs before the Terraform is applied, after the push gateway's image is pushed; e.g. pushes
     * the image of the application.
     *
     * @throws Exception if it fails
     */
    protected void beforeApply() throws Exception {
    }

    @Override
    public void cleanupTestFunctions() {
        try {
            new TerraformDeployer(terraformDir, terraformEnvironment()).destroy();
        } catch (Exception e) {
            throw new RuntimeException("Failed to destroy deployed functions", e);
        }
        deleteExistingResources();
    }

    /**
     * Creates the topics and buckets of {@code @EventTrigger(create = false)} functions, which the
     * generated Terraform reads with data sources. Buckets go to the region the functions use.
     */
    private void createExistingResources() throws Exception {
        String project = ServiceOptions.getDefaultProjectId();
        for (String topic : TerraformDataSources.names(terraformDir, "google_pubsub_topic", "name")) {
            HttpResponse<String> response = googleApi("PUT",
                    "https://pubsub.googleapis.com/v1/projects/" + project + "/topics/" + topic, "{}");
            if (response.statusCode() >= 300 && response.statusCode() != 409) {
                throw new IllegalStateException("Creating topic " + topic + " returned " + response.statusCode() + ": " + response.body());
            }
            System.out.println("📦 Created the existing topic " + topic);
        }
        String region = System.getenv().getOrDefault("GCP_REGION", "us-central1");
        for (String bucket : TerraformDataSources.names(terraformDir, "google_storage_bucket", "name")) {
            ObjectNode body = new ObjectMapper().createObjectNode().put("name", bucket).put("location", region);
            body.putObject("iamConfiguration").putObject("uniformBucketLevelAccess").put("enabled", true);
            HttpResponse<String> response = googleApi("POST",
                    "https://storage.googleapis.com/storage/v1/b?project=" + project, body.toString());
            if (response.statusCode() >= 300 && response.statusCode() != 409) {
                throw new IllegalStateException("Creating bucket " + bucket + " returned " + response.statusCode() + ": " + response.body());
            }
            System.out.println("📦 Created the existing bucket " + bucket);
        }
    }

    /** The Artifact Registry repository of the gateway images; its cleanup policy deletes them after 7 days. */
    protected static final String REPOSITORY = "cloudhopper-tck";
    /** The image of the push gateway this run deploys, {@code null} without push channels. */
    private static volatile String gatewayImage;

    /**
     * Builds the image of the push gateway from the jar of this build (target/push-gateway, see the
     * pom) and pushes it to Artifact Registry, so the TCK tests the gateway of the pull request,
     * not a published image. Only when the generated Terraform has a gateway (push.tf).
     */
    private void pushGatewayImage() throws Exception {
        Path pushTf = terraformDir.resolve("push.tf");
        if (!Files.isRegularFile(pushTf) || !Files.readString(pushTf).contains("google_cloud_run_v2_service")) {
            return;
        }
        Path jar = Path.of(System.getProperty("user.dir"), "target", "push-gateway", "push-gateway.jar");
        if (!Files.isRegularFile(jar)) {
            throw new IllegalStateException("No push gateway at " + jar + ": build the module push-gateway first");
        }
        String project = ServiceOptions.getDefaultProjectId();
        String region = System.getenv().getOrDefault("GCP_REGION", "us-central1");
        createRepository(project, region);
        String image = region + "-docker.pkg.dev/" + project + "/" + REPOSITORY + "/push-gateway:tck-"
                + System.currentTimeMillis();
        com.google.cloud.tools.jib.api.JibContainer container = com.google.cloud.tools.jib.api.Jib
                .from("gcr.io/distroless/java21-debian12")
                .addLayer(List.of(jar), com.google.cloud.tools.jib.api.buildplan.AbsoluteUnixPath.get("/app"))
                .setEntrypoint("java", "-jar", "/app/push-gateway.jar")
                .containerize(com.google.cloud.tools.jib.api.Containerizer.to(
                        com.google.cloud.tools.jib.api.RegistryImage.named(image)
                                .addCredential("oauth2accesstoken", getAccessToken())));
        gatewayImage = image.substring(0, image.lastIndexOf(':')) + "@" + container.getDigest();
        System.out.println("📦 Pushed the push gateway " + gatewayImage);
    }

    /** Creates the Docker repository of the gateway images, if it does not exist, and waits for it. */
    protected void createRepository(String project, String region) throws Exception {
        String repositories = "https://artifactregistry.googleapis.com/v1/projects/" + project + "/locations/" + region
                + "/repositories";
        if (googleApi("GET", repositories + "/" + REPOSITORY, null).statusCode() == 200) {
            return;
        }
        String body = "{\"format\": \"DOCKER\", \"description\": \"Images of the Cloudhopper TCK\","
                + " \"cleanupPolicyDryRun\": false, \"cleanupPolicies\": {\"delete-old\": {\"id\": \"delete-old\","
                + " \"action\": \"DELETE\", \"condition\": {\"olderThan\": \"604800s\"}}}}";
        HttpResponse<String> response = googleApi("POST", repositories + "?repositoryId=" + REPOSITORY, body);
        if (response.statusCode() >= 300 && response.statusCode() != 409) {
            throw new IllegalStateException("Creating repository " + REPOSITORY + " returned " + response.statusCode()
                    + ": " + response.body());
        }
        for (int i = 0; i < 30 && googleApi("GET", repositories + "/" + REPOSITORY, null).statusCode() != 200; i++) {
            Thread.sleep(2000);
        }
        System.out.println("📦 Created the repository " + REPOSITORY);
    }

    private void deleteExistingResources() {
        try {
            String project = ServiceOptions.getDefaultProjectId();
            for (String topic : TerraformDataSources.names(terraformDir, "google_pubsub_topic", "name")) {
                if (googleApi("DELETE", "https://pubsub.googleapis.com/v1/projects/" + project + "/topics/" + topic, null).statusCode() < 300) {
                    System.out.println("🧹 Deleted the existing topic " + topic);
                }
            }
            ObjectMapper mapper = new ObjectMapper();
            for (String bucket : TerraformDataSources.names(terraformDir, "google_storage_bucket", "name")) {
                HttpResponse<String> objects = googleApi("GET", "https://storage.googleapis.com/storage/v1/b/" + bucket + "/o", null);
                if (objects.statusCode() == 200) {
                    for (JsonNode item : mapper.readTree(objects.body()).path("items")) {
                        googleApi("DELETE", "https://storage.googleapis.com/storage/v1/b/" + bucket + "/o/"
                                + java.net.URLEncoder.encode(item.path("name").asText(), StandardCharsets.UTF_8), null);
                    }
                }
                if (googleApi("DELETE", "https://storage.googleapis.com/storage/v1/b/" + bucket, null).statusCode() < 300) {
                    System.out.println("🧹 Deleted the existing bucket " + bucket);
                }
            }
        } catch (Exception e) {
            System.out.println("❗ Could not delete the existing resources: " + e.getMessage());
        }
    }

    protected HttpResponse<String> googleApi(String method, String url, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + getAccessToken());
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Override
    public String getHttpUrl(String functionName) {
        try {
            usedFunctions.add(functionName);
            String key = functionNameToOutputKey(functionName);
            String url = TerraformUtil.getOutputString(terraformDir, key);
            return url;
        } catch (Exception e) {
            throw new RuntimeException("Failed to fetch HTTP URL from Terraform output", e);
        }
    }

    @Override
    public int getDeployedMinInstances(String functionName) {
        usedFunctions.add(functionName);
        try {
            // Terraform reads the function back from the API after apply, so the output is
            // the setting GCP stores, not only the requested one
            return Integer.parseInt(TerraformUtil.getOutputString(terraformDir, functionName + "_min_instance_count").trim());
        } catch (Exception e) {
            throw new RuntimeException("Failed to read min_instance_count of " + functionName + " from the Terraform output", e);
        }
    }

    @Override
    public int getDeployedMaxInstances(String functionName) {
        usedFunctions.add(functionName);
        try {
            return Integer.parseInt(TerraformUtil.getOutputString(terraformDir, functionName + "_max_instance_count").trim());
        } catch (Exception e) {
            throw new RuntimeException("Failed to read max_instance_count of " + functionName + " from the Terraform output", e);
        }
    }

    @Override
    public int getDeployedConcurrency(String functionName) {
        usedFunctions.add(functionName);
        try {
            return Integer.parseInt(TerraformUtil.getOutputString(terraformDir, functionName + "_max_request_concurrency").trim());
        } catch (Exception e) {
            throw new RuntimeException("Failed to read max_instance_request_concurrency of " + functionName + " from the Terraform output", e);
        }
    }

    @Override
    public double getDeployedCpu(String functionName) {
        usedFunctions.add(functionName);
        try {
            return Double.parseDouble(TerraformUtil.getOutputString(terraformDir, functionName + "_available_cpu").trim());
        } catch (Exception e) {
            throw new RuntimeException("Failed to read available_cpu of " + functionName + " from the Terraform output", e);
        }
    }

    @Override
    public java.util.Set<String> supportedCapabilities() {
        return java.util.Set.of(eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.LONG_HTTP_REQUESTS,
                eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.BINARY_REQUEST_BODIES,
                eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.SECRETS,
                eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.PROJECT_TERRAFORM_CONFIG,
                eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.PLATFORM_PERMISSIONS,
                eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.CORS,
                eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.PUSH,
                eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.REQUEST_CONCURRENCY);
    }

    @Override
    public String getDeployedIdentity(String functionName) {
        usedFunctions.add(functionName);
        try {
            // the service account the function runs as, read back from the function after apply
            return TerraformUtil.getOutputString(terraformDir, functionName + "_service_account").trim();
        } catch (Exception e) {
            throw new RuntimeException("Failed to read the service account of " + functionName + " from the Terraform output", e);
        }
    }

    @Override
    public String getDeployedScheduleTimezone(String functionName) {
        usedFunctions.add(functionName);
        try {
            // read back from the Cloud Scheduler job after apply
            return TerraformUtil.getOutputString(terraformDir, functionName + "_schedule_time_zone").trim();
        } catch (Exception e) {
            throw new RuntimeException("Failed to read the time zone of " + functionName + " from the Terraform output", e);
        }
    }

    @Override
    public String getApiDescription() {
        try {
            // the OpenAPI description the API Gateway config was created from
            return TerraformUtil.getOutputString(terraformDir, "api_openapi_description");
        } catch (Exception e) {
            throw new RuntimeException("Failed to read the OpenAPI description from the Terraform output", e);
        }
    }

    /**
     * The audience of the ID token for a direct call: the function's URL.
     *
     * @param url the URL that is called
     * @return the audience
     */
    protected String idTokenAudience(String url) {
        return url;
    }

    protected static String fetchIdToken(String targetUrl) throws IOException {
        IdTokenCredentials credentials = IdTokenCredentials.newBuilder()
                .setIdTokenProvider((IdTokenProvider) GoogleCredentials.getApplicationDefault())
                .setTargetAudience(targetUrl)
                .build();

        credentials.refresh();
        return credentials.getAccessToken().getTokenValue();
    }

    @Override
    public Object invokeFunctionDirect(String functionName, Object input) {
        usedFunctions.add(functionName);
        try {
            // the outputs are named after the functionId, the lower-case function name
            String outputKey = functionName.toLowerCase(java.util.Locale.ROOT) + "_direct_url";
            String functionUrl = TerraformUtil.getOutputString(terraformDir, outputKey);

            if (functionUrl == null || functionUrl.isEmpty()) {
                throw new IllegalStateException("No function URL found in Terraform output for " + outputKey);
            }

            String idToken = fetchIdToken(idTokenAudience(functionUrl));

            System.out.println("Calling " + functionUrl);

            ObjectMapper mapper = new ObjectMapper();

            HttpRequest request;
            if (input == null) {
                request = HttpRequest.newBuilder()
                        .uri(URI.create(functionUrl))
                        .header("Authorization", "Bearer " + idToken)
                        .GET()
                        .build();
            } else {
                // the function's input is the request body itself, as for every HTTP call of the function
                String payload = mapper.writeValueAsString(input);
                request = HttpRequest.newBuilder()
                        .uri(URI.create(functionUrl))
                        .header("Authorization", "Bearer " + idToken)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload))
                        .build();
            }

            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.ofString());

            System.out.println("Response " + response.body());

            JsonNode root = mapper.readTree(response.body());
            if (root.isObject() && root.has("result")) {
                return mapper.treeToValue(root.get("result"), Object.class);
            } else if (root.isValueNode()) {
                return mapper.treeToValue(root, Object.class);
            } else {
                return root;
            }

        } catch (Exception e) {
            throw new RuntimeException("Failed to invoke GCP function: " + functionName, e);
        }
    }

    @Override
    public List<String> fetchLogs(String functionName) {
        return fetchLogs(functionName, null);
    }

    /** Cloud Logging keeps the lines of earlier runs of the same service names: only those since {@code since}. */
    @Override
    public List<String> fetchLogs(String functionName, java.time.Instant since) {
        try (Logging logging = LoggingOptions.getDefaultInstance().getService()) {
            String services = serviceNames(functionName).stream()
                    .map(name -> "resource.labels.service_name=\"" + name + "\"")
                    .collect(java.util.stream.Collectors.joining(" OR "));
            String filter = "resource.type=\"cloud_run_revision\" AND (" + services + ")"
                    + (since == null ? "" : " AND timestamp>=\"" + since + "\"");

            Page<LogEntry> entries = logging.listLogEntries(Logging.EntryListOption.filter(filter));

            List<String> logs = new ArrayList<>();
            for (LogEntry entry : entries.iterateAll()) {
                if (entry.getPayload() != null) {
                    switch (entry.getPayload().getType()) {
                        case STRING:
                            logs.add(entry.getPayload().getData().toString());
                            break;
                        case JSON:
                            logs.add(entry.getPayload().getData().toString());
                            break;
                        case PROTO:
                            logs.add("[ProtoPayload] " + entry.getPayload().toString());
                            break;
                        default:
                            logs.add("[UnknownPayload] " + entry.getPayload().toString());
                            break;
                    }
                } else {
                    logs.add("[NoPayload] Empty log entry");
                }
            }
            return logs;
        } catch (Exception e) {
            return List.of("❗ Failed to fetch logs: " + e.getMessage());
        }
    }

    /**
     * @param functionName a function
     * @return the names of the Cloud Run services it runs in: the one of its Cloud Function
     */
    protected List<String> serviceNames(String functionName) {
        return List.of(NAME_PREFIX + functionName);
    }

    protected static String getAccessToken() throws IOException {
        GoogleCredentials credentials = GoogleCredentials.getApplicationDefault()
                .createScoped(List.of("https://www.googleapis.com/auth/cloud-platform"));
        credentials.refreshIfExpired();
        return credentials.getAccessToken().getTokenValue();
    }

    /**
     * Publishes a message to the Pub/Sub topic of that name in the default project.
     */
    @Override
    public void sendQueueMessage(String queueName, String message) {
        try {
            String project = ServiceOptions.getDefaultProjectId();
            String topic = deployedName(queueName, TerraformDataSources.names(terraformDir, "google_pubsub_topic", "name"));
            ObjectMapper mapper = new ObjectMapper();
            ObjectNode body = mapper.createObjectNode();
            body.putArray("messages").addObject()
                    .put("data", Base64.getEncoder().encodeToString(message.getBytes(StandardCharsets.UTF_8)));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://pubsub.googleapis.com/v1/projects/" + project + "/topics/" + topic + ":publish"))
                    .header("Authorization", "Bearer " + getAccessToken())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("Publish returned " + response.statusCode() + ": " + response.body());
            }
            System.out.println("📨 Published to Pub/Sub topic " + topic + ": " + response.body());
        } catch (Exception e) {
            throw new RuntimeException("Failed to publish a message to topic " + queueName, e);
        }
    }

    /**
     * Uploads an object with the Cloud Storage JSON API (simple upload).
     */
    @Override
    public void uploadObject(String name, String key, String content) {
        String bucket = deployedBucket(name);
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://storage.googleapis.com/upload/storage/v1/b/" + bucket
                            + "/o?uploadType=media&name=" + java.net.URLEncoder.encode(key, StandardCharsets.UTF_8)))
                    .header("Authorization", "Bearer " + getAccessToken())
                    .header("Content-Type", "text/plain")
                    .POST(HttpRequest.BodyPublishers.ofString(content))
                    .build();
            HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("Upload returned " + response.statusCode() + ": " + response.body());
            }
            System.out.println("📤 Uploaded " + key + " to Cloud Storage bucket " + bucket);
        } catch (Exception e) {
            throw new RuntimeException("Failed to upload " + key + " to bucket " + bucket, e);
        }
    }

    @Override
    public void deleteObject(String name, String key) {
        String bucket = deployedBucket(name);
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://storage.googleapis.com/storage/v1/b/" + bucket
                            + "/o/" + java.net.URLEncoder.encode(key, StandardCharsets.UTF_8)))
                    .header("Authorization", "Bearer " + getAccessToken())
                    .DELETE()
                    .build();
            HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300 && response.statusCode() != 404) {
                throw new IllegalStateException("Delete returned " + response.statusCode() + ": " + response.body());
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to delete " + key + " from bucket " + bucket, e);
        }
    }

    /** Existing resources have no prefix: the generated data sources look them up by their plain name. */
    private static String deployedName(String name, List<String> existing) {
        return existing.contains(name) ? name : NAME_PREFIX + name;
    }

    private String deployedBucket(String name) {
        try {
            return deployedName(name, TerraformDataSources.names(terraformDir, "google_storage_bucket", "name"));
        } catch (IOException e) {
            throw new RuntimeException("Could not read the existing buckets", e);
        }
    }

    private String functionNameToOutputKey(String functionName) {
        return functionName.toLowerCase().replace("function", "") + "_url";
    }

    /**
     * The TCK's configuration, and fewer parallel operations: deploying and destroying all test
     * functions at once exceeded Cloud Run's quota of write requests per minute and region.
     */
    protected java.util.Map<String, String> terraformEnvironment() {
        java.util.Map<String, String> environment = new java.util.HashMap<>(
                eu.cloudhopper.mc.test.tck.api.TckConfiguration.terraformEnvironment());
        environment.put("TF_CLI_ARGS_apply", "-parallelism=4");
        environment.put("TF_CLI_ARGS_destroy", "-parallelism=4");
        environment.put("TF_VAR_cloudhopper_name_prefix", NAME_PREFIX);
        // the secret that the function "secret" reads, stored in Secret Manager by main.tf
        if (gatewayImage != null) {
            environment.put("TF_VAR_cloudhopper_push_gateway_image", gatewayImage);
            // always running: no cold start of the gateway during the test
            environment.put("TF_VAR_cloudhopper_push_gateway_min_instances", "1");
        }
        // ping serves several requests per instance (RequestConcurrencyCompatibilityTest)
        environment.put("TF_VAR_cloudhopper_concurrency_by_function", "{ping = "
                + eu.cloudhopper.mc.test.tck.api.CapabilityAwareTest.TCK_CONCURRENCY + "}");
        environment.put("TF_VAR_tck_secret", eu.cloudhopper.mc.test.tck.api.TckConfiguration.SECRET);
        environment.put("TF_VAR_cloudhopper_secrets", "{\"" + eu.cloudhopper.mc.test.tck.api.TckConfiguration.SECRET_PROPERTY
                + "\" = \"cloudhopper-tck-secret\"}");
        return environment;
    }
}
