# Smoke tests

A smoke test calls the functions of a deployed application over HTTP: on a
Knative cluster, as the Spring Boot application on your machine, or in a cloud.
You write it as a JUnit test with a client that Cloudhopper generates from your
functions, so the test is typed, breaks at compile time when a function
changes, and can run a sequence of calls (create, read, delete).

## The generated client

When the project compiles, the annotation processor writes a client into
`target/generated-test-sources/cloudhopper`: one method per function, with the
function's path, query and header parameters, its body and its result type.

```java
@Function(name = "getOrder")
@HttpTrigger(method = "GET", path = "/orders/{id}")
public HttpResponse<Order> get(@PathParam("id") String id, @QueryParam("currency") String currency) { ... }
```

becomes

```java
public SmokeResponse<Order> getOrder(String id, String currency)   // GET /orders/{id}?currency=...
```

| Function | Client method |
|---|---|
| `@HttpTrigger` | the HTTP method and path of the trigger; path, query and header parameters and the body as parameters |
| `@ScheduledTrigger` | `POST /schedules/<function>`, runs the function once |
| `@EventTrigger` | `POST /events/<function>` with the event as the parameter |
| no trigger | `POST /functions/<function>` with the input as the parameter |

Schedules, events and functions without a trigger have these endpoints on
`springboot-http`, `knative` and `scaleway-terraform`; on the other targets the
method throws `UnsupportedOperationException`, since the cloud calls them
through its own services.

`SmokeResponse<T>` has `status()`, `headers()`, `header(name)`, `rawBody()` and
`body()`, the body as the function's result type (`T` of an `HttpResponse<T>`,
`Void` without a result). `assertOk()` (any 2xx) and `assertStatus(int)` fail
with the request and the answer in the message. Bodies are sent and read as
JSON, as the functions do; a `String` body is sent as it is.
`defaultHeader("Authorization", "Bearer ...")` adds a header to every request,
for functions that require a token.

The class is named after the artifactId (`my-shop` → `MyShopClient`) in the
package of the archetype; the compiler argument
`-AsmokeClient=com.example.shop.ShopClient` sets another name.

## Write a test

Name the class `*IT`, annotate it with `@CloudhopperSmokeTest` and take the
client as a parameter:

```java
@CloudhopperSmokeTest
class OrderSmokeIT {

    @Test
    void createAndRead(MyShopClient client) {
        Order created = client.createOrder(new OrderRequest("book")).assertStatus(201).body();
        assertEquals("book", client.getOrder(created.id(), "EUR").assertOk().body().item());
    }
}
```

Projects from the [archetype](../modules/maven-archetype.md) have an example,
`HelloSmokeIT`. `mvn test` does not run `*IT` classes, since nothing is deployed
there. To run them on every CI run against Knative in a kind cluster, see
[Exit test in CI](exit-test.md).

## Run the tests

Build the project for its target, deploy it, then run the tests with the
profile `smoke` and the base URL of the deployment:

```bash
mvn verify -Pknative,smoke -Dcloudhopper.smoke.url=http://my-shop.default.localhost:31080
```

The first request waits up to 60 seconds for an application that is still
starting. Failed tests fail the build.

After the tests, `cloudhopper:smoke-report` writes `target/smoke-test-report.json`
and `target/smoke-test-report.md` (see [The report](#the-report)). In a GitHub
Actions job the Markdown is also added to the job summary.

| Property | Default | |
|---|---|---|
| `cloudhopper.smoke.url` | (required) | base URL of the application; also the environment variable `CLOUDHOPPER_SMOKE_URL` |
| `cloudhopper.smoke.url.<function ID>` | | base URL of one function, where functions have URLs of their own: a Cloud Run service or function app per function, a Knative service per identity; also `CLOUDHOPPER_SMOKE_URL_<FUNCTION_ID>` |
| `cloudhopper.smoke.requireAll` | `false` | fail while a function is not tested, the manifest has no functions or no test passed; recommended for release runs |
| `cloudhopper.smoke.timeout` | `60` | timeout of one request, in seconds |
| `cloudhopper.smoke.wait` | `60` | how long the first request retries a refused connection, in seconds |
| `cloudhopper.smoke.target` | | the target whose manifest the report uses, when the build has several under `target/deployment` |
| `cloudhopper.smoke.skip` | `false` | skip the report; `-DskipITs` skips the tests and the report |

## The report

The report lists every function of the
[application manifest](../platforms/generator-overview.md#application-manifest),
with the tests that called it and their requests:

| Result | When |
|---|---|
| `failed` | a failed test called it |
| `passed` | a passed test called it, and no failed test did |
| `not tested` | otherwise: no test called it, only tests aborted by an assumption (`Assumptions.assumeTrue`) called it, or only calls outside a test method, e.g. in `@BeforeAll` |

It also has the project and its version, the Cloudhopper version, the target,
the base URL, the commit, the GitHub Actions run, whether `requireAll` was on,
and the number of tests that passed, failed and were aborted. The Markdown
lists the functions that were not tested in a section of their own.

`passed` in the report is true when no test failed; with `requireAll` also only
when every function of the manifest is tested, the manifest has functions and
at least one test passed. The build fails in the same cases, after the report
is written. For release runs, set `-Dcloudhopper.smoke.requireAll=true`.

### What a green run shows

- Every function marked `passed` answered the requests of a passed test with
  the status that test expected. The report shows what the tests asserted, not
  more: a test that only checks the status says nothing about the body.
- Only functions the tests call directly count. A function triggered by a queue
  message, a schedule or a storage event is `not tested` unless a test calls
  its `/events/<function>` or `/schedules/<function>` endpoint (on the targets
  that have them, see [The generated client](#the-generated-client)). A test
  that triggers it indirectly, e.g. by sending a queue message through another
  function, does not count for it.
- The requests appear in the report as method and path, with the values of
  path parameters; query, headers and body are left out. Do not use secret
  values as path parameters.

### Format

`smoke-test-report.json` follows the JSON schema
[smoke-test-report.schema.json](pathname:///schemas/smoke-test-report.schema.json).
`schemaVersion` is the version of the format; new fields can appear in the
same version, a field changes or goes away only with a new version. Examples:
[complete](pathname:///schemas/examples/smoke-test-report-complete.json),
[incomplete](pathname:///schemas/examples/smoke-test-report-incomplete.json)
(with `requireAll`, so `passed` is false), and
[with a failed test](pathname:///schemas/examples/smoke-test-report-failed.json).

## In an existing project

Add the test dependency, the generated sources and the profile to the pom, as
the archetype does:

```xml
<dependency>
    <groupId>eu.cloudhopper.mc</groupId>
    <artifactId>cloudhopper-smoke</artifactId>
    <version>${cloudhopper.version}</version>
    <scope>test</scope>
</dependency>
```

- `build-helper-maven-plugin`, goal `add-test-source` with
  `${project.build.directory}/generated-test-sources/cloudhopper`
- a profile `smoke` with `maven-failsafe-plugin` (goals `integration-test`,
  `verify`) and `cloudhopper-maven-plugin` (goal `smoke-report`)
- optionally `<arg>-AsmokeClient=...</arg>` in the compiler arguments
