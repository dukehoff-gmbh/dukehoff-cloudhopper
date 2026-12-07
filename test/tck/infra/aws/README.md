# AWS account for the TCK

Terraform for the AWS account the TCK of `aws-terraform` runs in: GitHub's OIDC provider and two
roles, which the workflows assume without stored keys.

| Role | Repository variable | Used by |
|---|---|---|
| `cloudhopper-tck-runner` | `AWS_TCK_ROLE_ARN` | `pr-check.yml`: deploys and destroys the TCK functions |
| `cloudhopper-tck-leftovers` | `AWS_LEFTOVERS_ROLE_ARN` | `tck-leftovers.yml`: lists resources left by a TCK run (read-only) |

The runner may only write resources named `ci-*` (the TCK deploys with the name prefix
`ci-<run>-<attempt>-`) and the bucket and queue `dukehoff-cloudhopper-tck-existing`. Use an
account that holds nothing else: the TCK creates IAM roles for its functions, so code in a PR
check can still give a `ci-*` role more rights.

The PR check does not apply this configuration. When a generator creates a new kind of AWS
resource, add the right to `tck-roles.tf` in the same pull request and apply it before the TCK
runs. Do not change the roles in the console: the next apply removes such a change.

## Prerequisites

- Lambda quota "Concurrent executions" (`L-B99A9384`) of at least 1000 in the TCK region. A new
  account starts with 10, and provisioned concurrency (the `minInstances` test) needs 10
  unreserved executions on top of it.
- Account-level S3 Block Public Access must allow public bucket policies: the authentication
  test publishes its issuer documents from a public bucket. Check with
  `aws s3control get-public-access-block --account-id <account>`: `BlockPublicPolicy` and
  `RestrictPublicBuckets` must be `false`, or there is no configuration.
- For a fork, set `tck_repository_subject` to its OIDC subject prefix
  (`gh api repos/<owner>/<repo>/actions/oidc/customization/sub`).

## Apply

```sh
export AWS_PROFILE=<profile of the TCK account> AWS_REGION=eu-central-1
account=$(aws sts get-caller-identity --query Account --output text)
state=cloudhopper-tck-terraform-state-$account

# once: the state bucket
aws s3api create-bucket --bucket $state --create-bucket-configuration LocationConstraint=$AWS_REGION
aws s3api put-bucket-versioning --bucket $state --versioning-configuration Status=Enabled

cd test/tck/infra/aws
terraform init -backend-config="bucket=$state" -backend-config="key=tck-account/terraform.tfstate" \
    -backend-config="region=$AWS_REGION"
terraform apply -var="account_id=$account"
```

Then point the repository at the roles:

```sh
gh variable set AWS_TCK_ROLE_ARN --body "$(terraform output -raw tck_runner_role_arn)"
gh variable set AWS_LEFTOVERS_ROLE_ARN --body "$(terraform output -raw tck_leftovers_role_arn)"
```
