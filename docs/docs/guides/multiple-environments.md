# Multiple environments

A build of a Cloudhopper project yields one artifact and one deployment directory per
target (`target/deployment/<target>`). Nothing in it is specific to an environment, so the
same build can be deployed as dev, test and prod: each environment is a separate Terraform
state with its own variables. Build once and deploy the same artifact to every
environment, instead of building per environment.

## What differs per environment

| What | Where |
|---|---|
| Configuration values | `cloudhopper_config` |
| Secrets | `cloudhopper_secrets` (references; the secrets themselves are created per environment) |
| Browser origins | `cloudhopper_cors` |
| Resource names | `cloudhopper_name_prefix`, and on Azure and GCP also `project_name` and `environment` |
| Account, subscription or project | the provider configuration in your `main.tf`, or the credentials of the deploying job |
| Terraform state | the backend configuration |

Keep the values in one variables file per environment, e.g. `env/dev.tfvars` and
`env/prod.tfvars`:

```hcl
cloudhopper_name_prefix = "dev-"
cloudhopper_config = {
  "report.recipient" = "reports-dev@example.com"
}
cloudhopper_cors = {
  allow_origins = ["https://dev.example.com"]
}
```

## Separate accounts or one shared account

The safest separation is one cloud account (AWS account, Azure subscription, GCP or
Scaleway project) per environment: names, quotas and permissions cannot collide, and the
prefix can stay empty.

If environments share an account, give each one its own `cloudhopper_name_prefix`. All
Terraform targets prepend it to the names of the resources they create:

| Target | Names with the prefix |
|---|---|
| `aws-terraform` | functions, roles, queues, buckets, tables, the API and the other resources |
| `azure-terraform` | resource group, storage accounts, plan, function apps, Application Insights; the queues, containers and tables are in the environment's storage account |
| `gcp-terraform` | functions, Pub/Sub topics, buckets, Eventarc triggers, Cloud Scheduler jobs, service accounts, the API Gateway and the source bucket |
| `scaleway-terraform` | container namespace, queues, buckets, database and credentials |

Resources declared with `existing = true` belong to another system and keep their names.
On Azure and GCP, `project_name` and `environment` are also part of several names; they
alone do not keep two environments apart on GCP (function, topic and bucket names do not
contain them), the prefix does.

Some names are global across all customers of a provider: S3 and Cloud Storage buckets,
Azure storage accounts and function apps, Scaleway Object Storage buckets. The buckets of
the function archives contain the account ID on AWS and the project ID on GCP; the
buckets of `@Bucket` parameters, the Azure storage accounts and the Azure function apps
do not. For those, choose a prefix (or `project_name`) that is unlikely to be taken. Names have length limits; on Azure, the storage account names are
shortened to 24 characters, and `terraform plan` fails if a function app name exceeds 60
characters.

Changing the prefix of an existing deployment renames its resources, which replaces
them: data in buckets, tables and queues does not move along.

For Knative, deploy each environment as its own Helm release, usually in a namespace of
its own; the services, sources and sinks are named after the release.

## Terraform state per environment

Every environment needs its own state. Configure the backend in your `main.tf` without the
values that differ (a partial configuration), and pass them when you initialize the
deployment directory:

```hcl
terraform {
  backend "s3" {}
}
```

```sh
cd target/deployment/aws-terraform
terraform init -reconfigure \
  -backend-config="bucket=my-terraform-state" \
  -backend-config="key=my-project/dev/terraform.tfstate" \
  -backend-config="region=eu-central-1"
terraform apply -var-file=../../../env/dev.tfvars
```

The other backends (`azurerm`, `gcs`, `s3` for Scaleway Object Storage) take
`-backend-config` the same way. Terraform workspaces work too, but a separate key per
environment makes it harder to apply one environment's variables to another's state.

## Promoting a build

In a pipeline, build once and keep the deployment directory with the artifact as the
build's result. Each environment's job then runs `terraform init` with its backend
configuration and `terraform apply` with its variables file, on the same directory. On AWS,
Azure and GCP, point `cloudhopper_artifact_dir` at the artifact if it is not at its build
location; Scaleway and Knative deploy the image you pushed, so every environment uses the
same image tag.
