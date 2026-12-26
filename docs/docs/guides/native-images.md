# Native images

Build your functions as a GraalVM native image wherever the target supports it. A native
image starts in milliseconds instead of seconds and needs a fraction of the memory, so cold
starts stop mattering and small instances are enough. The code stays the same: the native
build is one more Maven profile next to the target's profile.

| Target | Build with | Runs as | Details |
|---|---|---|---|
| AWS Lambda | `-Paws-terraform,aws-native` | executable `bootstrap` on the custom runtime `provided.al2023` | [AWS: Native image](../platforms/aws.md#native-image) |
| Spring Boot | `-Pspringboot-http,springboot-native` | container image from the generated Dockerfile | [Spring Boot: Native image](../platforms/springboot.md#native-image) |
| Knative | `-Pknative,springboot-native` | the same container image, in the Helm chart | [Knative: Native image](../platforms/knative.md#native-image) |
| Google Cloud Run (preview) | `-Pgcp-cloudrun,springboot-native` | the container image, `linux/amd64` | [Cloud Run: Native image](../platforms/gcp-cloudrun.md#native-image) |
| Scaleway | `-Pscaleway-terraform,springboot-native` | the same container image, `linux/amd64` | [Scaleway: Native image](../platforms/scaleway.md#native-image) |
| Google Cloud Functions, Azure Functions | not available | the JVM | |

The archetype adds `aws-native` and `springboot-native` to every project that is prepared for
one of these targets.

## Why native

Measured with the same functions:

- **AWS Lambda:** a cold start of a function with a JSON body took about 140 ms as a native
  image, against 1.2–1.8 s on the Java runtime (512–1024 MB) and about 840 ms with SnapStart.
  The native image needs about a third of the memory.
- **Spring Boot, Knative, Scaleway:** a small application starts in about 80 ms instead of
  1.5 s or more, with about a fifth of the memory. This matters most where instances scale
  to zero and the first request waits for the start.
- **Small instances:** on Lambda the CPU share grows with the memory. A JVM function with the
  default 128 MB gets so little CPU that its first request can take many seconds; a native
  image does not need the JIT warm-up and copes with that share.

## Build

```bash
mvn package -Paws-terraform,aws-native
```

```bash
mvn package -Pknative,springboot-native
docker build -t my-app -f target/deployment/knative/shared-resources_dockerfile..dockerfile .
```

- The build needs Docker: GraalVM compiles in a container, and native images cannot be
  cross-compiled. It takes about a minute on AWS and a few minutes for the Spring Boot image,
  and several GB of memory.
- The image is built for one architecture: `arm64` on AWS by default
  (`-Dnative.architecture=x86_64` for x86), the build machine's platform for the container
  image. Scaleway runs `linux/amd64`. A build for another architecture runs emulated and is
  much slower, so build on a matching machine or in CI.
- For the local edit-and-run loop, keep the JVM: `mvn install -Pspringboot-http` and
  `java -jar target/<artifactId>-<version>-springboot-http.jar` start in seconds without a
  native build.

## What your code needs

Most functions need nothing. The annotation processor generates the reflection configuration
for the body, result and queue message types of every function and the types they contain.

- Types that your code reads or writes as JSON itself, e.g. records it stores in a table or
  returns inside a `Map`, are marked with `@Reflective`; the types they contain come along.
  `@Reflective(types = {...})` registers types of a library.
- Code of your own that uses reflection, dynamic proxies or resources needs
  [reachability metadata](https://www.graalvm.org/latest/reference-manual/native-image/metadata/).
  Many libraries bring it; the
  [tracing agent](https://www.graalvm.org/latest/reference-manual/native-image/metadata/AutomaticMetadataCollection/)
  records it for the rest.
- Missing metadata fails with an `Error` (`MissingReflectionRegistrationError`), not an
  exception: the function answers 500, and the log names the type.

## Test before deploying

- **AWS:** `mvn verify -Paws-terraform,aws-native` runs `cloudhopper:native-smoke`. It starts
  the executable in the Lambda base image, once per function, and runs the request path of
  each; events listed in `src/test/native-smoke/events.json` also run the functions
  themselves. Missing metadata fails the build there, not after the deployment.
- **Container image:** run the image locally (`docker run -p 8080:8080 my-app`) and call it
  with the generated [smoke test](smoke-tests.md) client.

## When to stay on the JVM

- Google Cloud Functions and Azure Functions, which run Java on their own runtimes.
- Libraries that need reflection without metadata, until it is added.
