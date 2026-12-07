# The AWS account the TCK of aws-terraform runs in: GitHub's OIDC provider and the roles the
# workflows assume (tck-roles.tf). Meant for an account that holds nothing but the TCK.
# Applied by hand, not by the PR check; see README.md.

terraform {
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
  required_version = ">= 1.10" # use_lockfile

  # bucket, key and region come from -backend-config (see README.md)
  backend "s3" {
    use_lockfile = true
  }
}

variable "account_id" {
  description = "The TCK account; plan and apply refuse the credentials of any other account"
  type        = string
}

variable "region" {
  description = "Region of the TCK deployments (the repository variable AWS_REGION)"
  type        = string
  default     = "eu-central-1"
}

# Credentials come from the environment (AWS_PROFILE).
provider "aws" {
  region              = var.region
  allowed_account_ids = [var.account_id]

  default_tags {
    tags = {
      application = "cloudhopper-tck-account"
    }
  }
}

locals {
  tck_account = var.account_id
  tck_region  = var.region
}

# GitHub's OIDC provider: each workflow run gets a token that may assume the roles in tck-roles.tf.
resource "aws_iam_openid_connect_provider" "github" {
  url            = "https://token.actions.githubusercontent.com"
  client_id_list = ["sts.amazonaws.com"]
}
