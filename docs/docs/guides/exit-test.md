# Exit test in CI

An exit test shows on every CI run that your functions are not tied to the
target they run on: the same code is built for a second target, deployed and
tested. Cloudhopper's template uses [Knative](../platforms/knative.md) on a
[kind](https://kind.sigs.k8s.io) cluster inside the GitHub Actions runner, so it
needs no second cloud account, no credentials and leaves nothing behind.

## What it checks

1. The project builds for the `knative` target.
2. The generated Helm chart installs, and the Knative services, schedules
   (`PingSource`) and queue consumers (`KafkaSource`) become ready. This
   needs every required configuration property to have a value.
3. The [smoke tests](smoke-tests.md) (`*IT` classes with
   `@CloudhopperSmokeTest`) pass against the running services.

The [smoke test report](smoke-tests.md#the-report) lists every function as
passed, failed or not tested, and is attached to the run and shown in its
summary. A green run shows only what the tests call and assert: a function that
a queue, a schedule or a storage event triggers counts as tested only when a
test calls its `/events/<function>` or `/schedules/<function>` endpoint (see
[What a green run shows](smoke-tests.md#what-a-green-run-shows)). Without
`requireAll`, untested functions do not fail the run.

## Set it up

New projects get it with the archetype option `exitTest`:

```bash
mvn archetype:generate \
  -DarchetypeGroupId=eu.cloudhopper.mc \
  -DarchetypeArtifactId=cloudhopper-maven-archetype-core \
  -DgeneratorIds=aws-terraform \
  -DexitTest=true \
  ...
```

The project then has the `knative` profile in addition to its own targets, and
these files:

| File | Content |
|---|---|
| `.github/workflows/exit-test.yml` | the workflow: on pushes to `main`, pull requests and by hand |
| `ci/kind-setup.sh` | creates the kind cluster: Knative Serving (Kourier) and Eventing, the Knative Kafka source and sink, a single-node Kafka, an S3-compatible storage (SeaweedFS) and PostgreSQL |
| `ci/exit-test.sh` | builds the project, the image and installs the chart, then runs `mvn verify -Pknative,smoke` against the services |
| `ci/exit-test-values.yaml` | the Helm values for the test: Kafka, storage and database of the cluster, and the configuration of your functions |

In an existing project, copy the three files from a project generated with
`exitTest=true`, and add the `knative` profile and the `smoke` profile (see
[Smoke tests](smoke-tests.md#in-an-existing-project)).

## Configuration and secrets

Functions with required configuration (`@ConfigProperty` without a default)
need test values. Put them into `ci/exit-test-values.yaml`, as environment
variables (`smtp.host` → `SMTP_HOST`):

```yaml
env:
  - name: SMTP_HOST
    value: localhost
```

Secret values come from Kubernetes secrets: create them in the workflow from
GitHub secrets, before `ci/exit-test.sh`, and reference them under `secrets` in
the values (see [Knative: Secrets](../platforms/knative.md#secrets)).
`ci/exit-test.sh` stops before the installation when a required property has
no value.

Buckets of the functions are created in the cluster's storage; tables are
created by the application; queues by Kafka.

## Run it locally

With Docker, kind, Helm, kubectl and jq:

```bash
bash ci/kind-setup.sh     # once
bash ci/exit-test.sh
```

The services answer at `http://<release>.default.localhost:31080`, where the
release is the artifactId; functions with an identity of their own run in the
service `<release>-<identity>`. Your system must resolve these host names to
`127.0.0.1` (on a CI runner the script adds them to `/etc/hosts`).
Arguments of `ci/exit-test.sh` are passed to Maven, e.g.
`-Dcloudhopper.smoke.requireAll=true` to fail while a function has no passed
smoke test; we recommend it for release runs.
`kind delete cluster --name cloudhopper` removes the cluster.

## Against a second cloud

The smoke tests run against any deployment: deploy the project for a second
cloud target, run `mvn verify -P<target>,smoke` with its URL, and destroy it
again. Where each function has a URL of its own (Google Cloud, Azure), pass
`-Dcloudhopper.smoke.url.<function ID>=<URL>` per function. This costs a cloud
account and a deployment per run; the kind cluster does not.
