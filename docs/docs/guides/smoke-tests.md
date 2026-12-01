# Smoke tests

Two goals of the `cloudhopper-maven-plugin` check a deployed application over
HTTP: `smoke-init` creates test cases from the
[application manifest](../platforms/generator-overview.md#application-manifest),
`smoke-test` runs them against a base URL. They work on every target that has a
URL: a Knative service, the Spring Boot application on your machine or a cloud
deployment.

The cases are a starting point, not generated assertions. Path and query
parameters, request bodies and the data a function expects depend on your
application, so nothing is called until you fill in a case and enable it.

## Create the cases

Build the project for a target, then create the cases:

```bash
mvn package -Pknative
mvn cloudhopper:smoke-init
```

`smoke-init` writes `src/test/smoke/smoke.json` with one case per trigger of
every function, all disabled:

```json
[
  {
    "function": "getorder",
    "enabled": false,
    "method": "GET",
    "path": "/orders/{id}",
    "query": { },
    "headers": { }
  },
  {
    "function": "nightlycleanup",
    "enabled": false,
    "method": "POST",
    "path": "/schedules/nightlycleanup",
    "query": { },
    "headers": { }
  }
]
```

| Trigger | Case |
|---|---|
| HTTP | method and path of the trigger; placeholders such as `{id}` stay until you replace them; an empty JSON body for methods with a body |
| schedule | `POST /schedules/<function>`, which runs the function once (Spring Boot and Knative) |
| queue event | `POST /events/<function>` with an empty JSON object as the message |
| storage event | `POST /events/<function>` with `{"bucket": ..., "key": "smoke-test.txt", "size": 0}` |

An existing `smoke.json` stays as it is; `smoke-init` then lists the functions
that have no case in it.

## Fill them in

| Field | Content |
|---|---|
| `function` | the function ID, as in the manifest |
| `enabled` | `true` to run the case |
| `method`, `path` | the request; the path is appended to the base URL |
| `query`, `headers` | name and value |
| `body` | a JSON value, sent as JSON; a string is sent as it is |
| `status` | the expected status; without it, any 2xx passes |
| `contains` | a text the answer must contain (optional) |

```json
{
  "function": "getorder",
  "enabled": true,
  "method": "GET",
  "path": "/orders/smoke-test-1",
  "status": 200,
  "contains": "\"id\":\"smoke-test-1\""
}
```

Several cases per function are fine, e.g. one that creates a record and one
that reads it. Cases run in the order of the file.

## Run them

```bash
mvn cloudhopper:smoke-test -Dcloudhopper.smoke.url=http://shop.default.localhost:31080
```

A case fails on another status, a missing text, a path that still has a
placeholder, or when the service does not answer. A refused connection is
retried for up to 60 seconds, for a service that is still starting. A case for
a function that is not in the manifest (renamed or removed) is an error.

The goal writes `target/smoke-test-report.json` and `target/smoke-test-report.md`.
The report has the project, versions, target, base URL, commit and time, and
lists every function of the manifest as `passed`, `failed` or `not tested`, so
it shows what the run did not check. In a GitHub Actions job the Markdown
summary is also added to the job summary.

| Property | Default | |
|---|---|---|
| `cloudhopper.smoke.url` | (required) | base URL of the application |
| `cloudhopper.smoke.requireAll` | `false` | fail while a function has no enabled case |
| `cloudhopper.smoke.target` | | the target whose manifest to use, when the build has several under `target/deployment` |
| `cloudhopper.smoke.manifest` | | another manifest file |
| `cloudhopper.smoke.cases` | `src/test/smoke/smoke.json` | another case file |
| `cloudhopper.smoke.timeout` | `60` | timeout of one request, in seconds |
| `cloudhopper.smoke.wait` | `60` | how long a refused connection is retried, in seconds |
| `cloudhopper.smoke.skip` | `false` | skip the goal |

## The plugin in your project

Projects from the [archetype](../modules/maven-archetype.md) declare the plugin,
so `mvn cloudhopper:...` works. In another project, add it to the
`pluginManagement` of the pom:

```xml
<plugin>
    <groupId>eu.cloudhopper.mc</groupId>
    <artifactId>cloudhopper-maven-plugin</artifactId>
    <version>${cloudhopper.version}</version>
</plugin>
```
