---
title: Spring Boot
sidebar_label: Spring Boot
---

# Spring Boot

The profile `springboot-http` turns the functions into one Spring Boot application
that runs on any server or container platform: every function gets HTTP endpoints,
schedules run in-process or are called from outside, and queues are delivered over
HTTP or from Kafka. The targets [Knative](knative.md) and
[Scaleway](scaleway.md) build on this application.

## What is generated

| Template | Output | Purpose |
|---|---|---|
| `handler.ftl` | Java | `@RestController` per HTTP function |
| `function.ftl` | Java | `@RestController` with `GET`/`POST /functions/<function name>` per function (direct invocation) |
| `event.ftl` | Java | `@RestController` with `POST /events/<function name>` per event-triggered function |
| `eventRoute.ftl` | properties | Where an event-triggered function accepts its events, for tools such as the TCK binding |
| `schedule.ftl` | Java | `@RestController` with `POST /schedules/<function name>` per scheduled function, for an external scheduler |
| `scheduleJob.ftl` | Java | In-process `@Scheduled` job per scheduled function (`cloudhopper.schedules.in-process`) |
| `dockerfile.ftl` | Dockerfile | Container image for the service |

## The application

The project contains the `@SpringBootApplication` class (the archetype creates it
in `src/main/springboot-http`), and the profile builds an executable jar,
`<artifactId>-<version>-springboot-http.jar`, which the Dockerfile packages.
Like on the other targets, a `String` result is returned as JSON (`"pong"`).
It listens on port 8080, like a Spring Boot application by default: set
`server.port` to change it, as an argument (`--server.port=8081`), in
`application.properties` or as the environment variable `SERVER_PORT`.

The target requires Spring Boot 4 (the archetype uses 4.1). The web starter is
`spring-boot-starter-webmvc`, and Spring MVC serializes with Jackson 3
(`tools.jackson.*`). Jackson annotations (`com.fasterxml.jackson.annotation.*`)
work unchanged. Applications built with Cloudhopper 1.2 or earlier used Spring
Boot 3.2: see the Spring Boot 4 migration guide for changes in your own code.

## Sending messages

A [`@Queue`](../guides/writing-functions.md#sending-messages) publisher delivers
to the queue-triggered functions of the same service: in-process, on a background
thread, retried up to `cloudhopper.events.in-process.max-attempts` times (default
3, pause `cloudhopper.events.in-process.backoff`, default 1 s) and dropped with a
log entry after that; messages do not survive a restart. With Kafka (below), it
sends to the topic of the queue instead and waits for Kafka's acknowledgement;
`cloudhopper.publisher=kafka` sends to Kafka without consuming the topics in the
application, for platforms that deliver them to `POST /events/<function name>`
themselves. A `PublisherFactory` of another runtime module on the classpath, such
as the SQS publisher of `provider-s3-sqs`, takes precedence over in-process delivery;
`cloudhopper.publisher=in-process` keeps in-process delivery anyway.

## Push to browsers

[Push channels](../guides/writing-functions.md#pushing-to-browsers) run in the
application. Browsers connect to the WebSocket endpoint
`/cloudhopper/push/<channel>`, and the application keeps the connections in memory
and calls the `@EventTrigger(source = PUSH)` functions in the background, once per
connect and disconnect. There is no HTTP route for these events.

- **One instance.** A message reaches the browsers connected to the instance that
  sends it. Several instances behind a load balancer would each reach only their
  own browsers, so run a single instance for push.
- **`cloudhopper.push.key`** (Base64, at least 32 bytes) signs the tickets. Without
  it the application creates a key when it starts. Tickets are then valid only
  until it stops, which is fine for one instance.
- **`cloudhopper.push.url`** sets the start of the ticket URLs, e.g.
  `wss://app.example.com`. Without it the URL is built from the request that asks
  for the ticket (`ws://` for HTTP, `wss://` for HTTPS), as a proxy reports it in
  `X-Forwarded-Proto` and `X-Forwarded-Host`. A ticket handed out outside an HTTP
  request (a scheduled or event function) needs the property.
- A proxy in front of the application must pass WebSocket upgrades on.
  The application pings every connection every 30 seconds, so idle connections
  stay open through proxies with idle timeouts.
- Pages of any origin can connect: the token in the URL authorizes the
  connection, not the origin.

## Buckets

A [`@Bucket`](../guides/writing-functions.md#reading-and-writing-buckets) store
keeps each bucket in a directory below `cloudhopper.blobstore.dir` (default
`buckets`, relative to the working directory), named like the bucket, or like
`cloudhopper.bucket.<name>.name` if that is set. This suits local runs and tests;
the declared `access` is checked as on the clouds.

For S3 or S3-compatible storage (for example MinIO), add
`eu.cloudhopper.mc:provider-s3-sqs`; its store takes precedence over the
directories. The module also contains an SQS publisher, which then takes over
`@Queue` publishers: set `cloudhopper.publisher=in-process` to keep delivering them
in-process. It signs with `cloudhopper.blobstore.s3.access-key-id` and
`cloudhopper.blobstore.s3.secret-access-key`, or else with `AWS_ACCESS_KEY_ID` and
`AWS_SECRET_ACCESS_KEY` (and `AWS_SESSION_TOKEN`), in the region `cloudhopper.blobstore.s3.region` or
`AWS_REGION`; `cloudhopper.blobstore.s3.endpoint` sets the endpoint of an
S3-compatible store, which is then addressed by path
(`<endpoint>/<bucket>/<key>`).

## Tables

A [`@Table`](../guides/writing-functions.md#reading-and-writing-tables) store
keeps the items in memory, one table per name (or per
`cloudhopper.table.<name>.name`). This suits local runs and tests: the items are
lost when the application stops, and every instance has its own. The declared
`access` is checked as on the clouds. A `KeyValueStoreFactory` of another
runtime module on the classpath takes precedence: with
`eu.cloudhopper.mc:provider-jdbc-keyvalue` and the property
`cloudhopper.keyvalue.jdbc.url` (plus `.username` and `.password`) the tables are
kept in PostgreSQL, as on [Knative](knative.md#tables).

## Queues from Kafka

On Spring Boot, `@EventTrigger(source = EventSource.QUEUE, name = "<queue>")`
always has the endpoint `POST /events/<function name>`. To consume the queue
from Kafka instead, add the Kafka starter to the project and set one property; the
function code stays the same:

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-kafka</artifactId>
</dependency>
```

Since Spring Boot 4, `spring-kafka` alone is not enough: the Kafka
auto-configuration that provides the connection is part of the starter.

```properties
cloudhopper.events.broker=kafka
spring.kafka.bootstrap-servers=kafka:9092
```

Every queue-triggered function then consumes the topic `<queue>`:

- The consumer group is `cloudhopper-<function id>`, so the replicas of the
  service share the messages and each function sees each message once. Change
  the prefix with `cloudhopper.events.kafka.group-id-prefix`.
- A message is committed after the function returned. When the function throws,
  it is delivered again after `cloudhopper.events.kafka.backoff` (default `1s`),
  up to `cloudhopper.events.kafka.max-attempts` times (default `5`), and then
  published to the topic `<queue>.DLT`.
- A new consumer group starts with the oldest message in the topic, as a new
  queue subscription does on the cloud targets.
- `EventMetadata` gets the CloudEvents attributes of the Kafka binding
  (`ce_id`, `ce_source`, `ce_time` headers); without them the id is
  `<topic>-<partition>-<offset>`, which stays the same when a message is
  delivered again, and the time is the record timestamp. Other headers become
  the attributes.

Manage the versions with the Spring Boot BOM (`spring-boot-dependencies` or
`spring-boot-starter-parent`). Without it, Maven may pick the SLF4J 1.7 that
`kafka-clients` declares, and Spring Boot does not start.

The endpoint follows the CloudEvents HTTP binding (`ce-id`, `ce-source`,
`ce-time` headers), so a Knative `Trigger` or another CloudEvents sender can
deliver to `POST /events/<function name>` without Kafka on the classpath.

## JVM heap in the container

The generated Dockerfile starts the JVM with a heap that follows the container's memory
limit: it starts at half of the limit (`-XX:InitialRAMPercentage=50`) and grows to three
quarters (`-XX:MaxRAMPercentage=75`). With its defaults, the JVM keeps a quarter as the
maximum and starts much smaller. In a 512 MiB container the heap then stays at about 60 MB,
and a function that allocates a lot spends much of its time collecting garbage. In a
measurement on Cloud Run, a function that parses and groups 40,000 JSON records took
about 60 ms with these settings and 100–200 ms with the defaults.

- Without a memory limit (for example `docker run` without `-m`), the JVM keeps its
  defaults, which refer to the memory of the machine.
- `JAVA_OPTS` adds options to `java` and overrides these settings, e.g.
  `JAVA_OPTS=-XX:MaxRAMPercentage=60` where the application needs more memory outside the
  heap.
- The native image is not affected; it sizes its heap from the memory itself.

## Native image

The application can run as a GraalVM native image instead of on the JVM: it starts in well under a
second (Spring reports about 80 ms for a small application instead of 1.5 s or more) and needs
about a fifth of the memory. This matters most where instances scale to zero, as on
[Knative](knative.md) and [Scaleway](scaleway.md), which run the same application.

Build with the profile `springboot-native` in addition to the target's profile, then build the
image from the generated Dockerfile:

```bash
mvn package -Pspringboot-http,springboot-native
docker build -t my-app -f target/deployment/springboot-http/shared-resources_dockerfile..dockerfile .
```

- The profile runs Spring AOT (`process-aot`); the generated Dockerfile then compiles the native
  image with GraalVM (`ghcr.io/graalvm/native-image-community:25.0.2`) in its first stage and
  copies the executable into a small Debian image. The compilation takes a few minutes and
  several GB of memory. Where Docker has little memory, limit the compiler with
  `--build-arg NATIVE_IMAGE_OPTIONS=-J-Xmx3g` (slower).
- The image is built for the platform of the build; `docker build --platform` selects another
  one, which runs emulated and is much slower.
- Spring AOT fixes the application's conditions at build time. Cloudhopper's own switches
  (`cloudhopper.publisher`, `cloudhopper.events.broker`, `cloudhopper.push.key`, `cloudhopper.push.url`, `cloudhopper.schedules.in-process`,
  `cloudhopper.schedules.endpoint`, `cloudhopper.functions.direct-endpoint`) are read at runtime,
  so one image serves every deployment; conditions in your own code are fixed by the build.
- Jackson binds the functions' body, result and queue message types reflectively, and Spring AOT
  does not see them behind the generated controllers. The annotation processor generates the
  reflection configuration for these types and the types they contain
  (`META-INF/native-image/cloudhopper/<function>/reachability-metadata.json`), with their
  array types.
- Types the application reads or writes as JSON itself, e.g. records it stores in a table or
  returns inside a `Map`, are marked with `@Reflective`; the types they contain come along:

  ```java
  @Reflective
  public record Measurement(String detected, List<Day> days) { }
  ```

  `@Reflective(types = {...})` registers types of a library the same way. Each type gets a file
  of its own (`META-INF/native-image/cloudhopper/types/<type>/`). As an escape hatch,
  `-AnativeReflectionPackages=<package>` (archetype property `native.reflection.packages`)
  registers the classes of a package themselves, without the types they refer to.
- Missing metadata fails with an `Error` (`MissingReflectionRegistrationError`), not an
  exception: the function answers 500, and the log names the type.
- Code of your own that uses reflection, proxies or resources needs
  [reachability metadata](https://www.graalvm.org/latest/reference-manual/native-image/metadata/)
  or Spring's `RuntimeHints`.

## Runtime modules

The archetype adds these dependencies to the profile; add them yourself in a project of your own:

| Dependency | Scope | Contains |
|---|---|---|
| `eu.cloudhopper.mc:generator-springboot` | `provided`: only the annotation processor uses it | Templates and template registration |
| `eu.cloudhopper.mc:provider-springboot` | compile | Base classes of the generated controllers (`SpringBootRequestHandler`, `SpringBootEventHandler`), the publishers (in-process, Kafka), the Kafka delivery (`cloudhopper.events.broker=kafka`) and the push channels (WebSocket, with `spring-boot-websocket`) |
| `eu.cloudhopper.mc:provider-http` | compile | `HandlerContext` for HTTP services |
| `org.springframework.boot:spring-boot-starter-webmvc` | compile | Spring MVC |
| `org.springframework.boot:spring-boot-starter-kafka` | compile, optional | Only for queues from Kafka |
