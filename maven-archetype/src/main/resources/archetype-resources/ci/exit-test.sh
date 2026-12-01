#!/usr/bin/env bash
# Exit test: builds this project for the knative target, installs it on the kind cluster of
# ci/kind-setup.sh and runs the smoke tests (*IT classes with @CloudhopperSmokeTest) against it.
# It shows that the same code builds, starts and answers on a second target.
#
#   ci/kind-setup.sh     # once: the cluster with Knative, Kafka, S3-compatible storage, PostgreSQL
#   ci/exit-test.sh      # build, install, test; the report is target/smoke-test-report.md
#
# Configuration of the functions: ci/exit-test-values.yaml (Helm values of the chart).
# Environment: CLUSTER (kind cluster, default cloudhopper), NAMESPACE (default), PORT (31080),
# MVN (the Maven command, default mvn -B -ntp).
set -euo pipefail

CLUSTER=${CLUSTER:-cloudhopper}
NAMESPACE=${NAMESPACE:-default}
PORT=${PORT:-31080}
MVN=${MVN:-mvn -B -ntp}
VALUES=ci/exit-test-values.yaml
DEPLOYMENT=target/deployment/knative
cd "$(dirname "$0")/.."

echo "::group::Build for knative"
$MVN package -Pknative -DskipTests
echo "::endgroup::"

MANIFEST=$DEPLOYMENT/cloudhopper-manifest.json
RELEASE=$(sed -n 's/^name: *//p' $DEPLOYMENT/chart/Chart.yaml | head -1)
IMAGE=dev.local/$RELEASE:exit-$(date +%s)

# required configuration (@ConfigProperty without a default) that the values do not set
missing=()
for name in $(jq -r '[.functions[].bindings.config[] | select(.required) | .name] | unique | .[]' "$MANIFEST"); do
  variable=$(echo "$name" | tr '[:lower:].-' '[:upper:]__')
  if ! grep -Eq "(name|property): *\"?($variable|$name)\"?\s*$" "$VALUES"; then
    missing+=("$name ($variable)")
  fi
done
if [ ${#missing[@]} -gt 0 ]; then
  echo "::error::Required configuration without a value in $VALUES: ${missing[*]}"
  exit 1
fi

echo "::group::Image $IMAGE"
docker build -q -t "$IMAGE" -f "$DEPLOYMENT/shared-resources_dockerfile..dockerfile" .
kind load docker-image "$IMAGE" --name "$CLUSTER"
echo "::endgroup::"

echo "::group::Buckets and credentials"
# the buckets of the functions; the chart creates none
for bucket in $(jq -r '[.functions[].bindings.buckets[].name] | unique | .[]' "$MANIFEST"); do
  kubectl exec --namespace blobstore deployment/s3 -- sh -c \
    "echo 's3.bucket.list' | weed shell | grep -q '^  $bucket\b' || echo 's3.bucket.create -name $bucket' | weed shell"
done
# the keys of the storage and the database user that ci/kind-setup.sh configures
kubectl create secret generic exit-test-blobstore --namespace "$NAMESPACE" --dry-run=client -o yaml \
  --from-literal=access-key-id=cloudhopper-tck --from-literal=secret-access-key=cloudhopper-tck-secret | kubectl apply -f -
kubectl create secret generic exit-test-keyvalue --namespace "$NAMESPACE" --dry-run=client -o yaml \
  --from-literal=username=cloudhopper-tck --from-literal=password=cloudhopper-tck-secret | kubectl apply -f -
echo "::endgroup::"

echo "::group::Install the chart as release $RELEASE"
helm upgrade --install "$RELEASE" "$DEPLOYMENT/chart" --namespace "$NAMESPACE" --values "$VALUES" \
  --set image.repository="${IMAGE%:*}" --set image.tag="${IMAGE##*:}"
kubectl wait --namespace "$NAMESPACE" ksvc,pingsource,kafkasource,kafkasink \
  --selector "app.kubernetes.io/instance=$RELEASE" --for=condition=Ready --timeout=300s
echo "::endgroup::"

# one Knative service per identity: <release> for functions without one, <release>-<identity> else
url() {
  local service=$RELEASE${1:+-$1}
  local host=$service.$NAMESPACE.localhost
  # the ingress answers on the loopback address; a CI runner does not resolve *.localhost by itself
  if [ -n "${CI:-}" ] && ! grep -q " $host\$" /etc/hosts; then
    echo "127.0.0.1 $host" | sudo tee -a /etc/hosts > /dev/null
  fi
  echo "http://$host:$PORT"
}
args=(-Dcloudhopper.smoke.url="$(url '')" -Dcloudhopper.smoke.target=knative)
while IFS='=' read -r id unit; do
  [ -n "$unit" ] && args+=(-Dcloudhopper.smoke.url."$id"="$(url "$unit")")
done < <(grep -v '^#' $DEPLOYMENT/META-INF/function-units.properties | grep '=' || true)

echo "::group::Smoke tests"
status=0
$MVN verify -Pknative,smoke "${args[@]}" "$@" || status=$?
echo "::endgroup::"
if [ $status -ne 0 ]; then
  kubectl get ksvc,pods --namespace "$NAMESPACE" || true
  kubectl logs --namespace "$NAMESPACE" --selector "app.kubernetes.io/instance=$RELEASE" --tail=100 || true
fi
exit $status
