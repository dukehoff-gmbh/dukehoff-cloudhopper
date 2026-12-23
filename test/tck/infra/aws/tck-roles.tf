# Roles for the compatibility tests (TCK) of dukehoff-gmbh/dukehoff-cloudhopper, assumed via
# GitHub OIDC. Their ARNs are the repository variables AWS_TCK_ROLE_ARN and AWS_LEFTOVERS_ROLE_ARN.
#
# Scope: the TCK deploys with the name prefix ci-<run>-<attempt>- (TF_VAR_cloudhopper_name_prefix)
# and tags everything with cloudhopper-purpose=tck. Write access is limited to ci-* resources,
# plus the bucket and queue dukehoff-cloudhopper-tck-existing that the TCK creates before the
# deployment to test references to existing resources.
# Residual risk: the TCK must create roles with inline policies for its Lambdas, so code that
# runs in a PR check can still grant a ci-* role more rights. The account holds nothing else,
# and only collaborators can open PRs that receive the OIDC token (pull requests from forks get
# none).

# The repository uses immutable OIDC subjects: owner and repository carry their numeric ids
# (repo:<owner>@<id>/<repo>@<id>:...), so a renamed or recreated repository with the same name
# cannot assume the roles. Shown by: gh api repos/<owner>/<repo>/actions/oidc/customization/sub
variable "tck_repository_subject" {
  description = "OIDC subject prefix of the repository whose TCK workflows may assume the TCK roles"
  default     = "repo:dukehoff-gmbh@126461259/dukehoff-cloudhopper@1436102899"
}

locals {
  region_arn = "${local.tck_region}:${local.tck_account}"
}

# --- PR check: deploys and destroys the TCK functions ---

data "aws_iam_policy_document" "tck_runner_trust" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:aud"
      values   = ["sts.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values = [
        "${var.tck_repository_subject}:pull_request",        # pr-check.yml on pull requests
        "${var.tck_repository_subject}:ref:refs/heads/main", # pr-check.yml via workflow_dispatch on main
      ]
    }
  }
}

resource "aws_iam_role" "tck_runner" {
  name                 = "cloudhopper-tck-runner"
  description          = "Assumed by the dukehoff-cloudhopper PR check to deploy and destroy TCK functions"
  assume_role_policy   = data.aws_iam_policy_document.tck_runner_trust.json
  max_session_duration = 4 * 3600
}

data "aws_iam_policy_document" "tck_runner" {
  statement {
    sid       = "Functions" # includes aliases and provisioned concurrency (function:ci-*:live)
    actions   = ["lambda:*"]
    resources = ["arn:aws:lambda:${local.region_arn}:function:ci-*"]
  }
  statement {
    sid = "EventSourceMappings" # SQS triggers; their ARNs carry no function name
    actions = [
      "lambda:CreateEventSourceMapping", "lambda:DeleteEventSourceMapping", "lambda:GetEventSourceMapping",
      "lambda:UpdateEventSourceMapping", "lambda:ListEventSourceMappings",
      "lambda:TagResource", "lambda:UntagResource", "lambda:ListTags",
    ]
    resources = ["*"]
  }
  statement {
    sid = "ExecutionRoles"
    actions = [
      "iam:CreateRole", "iam:DeleteRole", "iam:GetRole", "iam:TagRole", "iam:UntagRole", "iam:UpdateRole",
      "iam:ListRolePolicies", "iam:ListAttachedRolePolicies", "iam:ListInstanceProfilesForRole",
      "iam:PutRolePolicy", "iam:GetRolePolicy", "iam:DeleteRolePolicy",
    ]
    resources = ["arn:aws:iam::${local.tck_account}:role/ci-*"]
  }
  statement {
    sid       = "ManagedPoliciesForExecutionRoles"
    actions   = ["iam:AttachRolePolicy", "iam:DetachRolePolicy"]
    resources = ["arn:aws:iam::${local.tck_account}:role/ci-*"]
    condition {
      test     = "ArnEquals"
      variable = "iam:PolicyARN"
      values   = ["arn:aws:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"]
    }
  }
  statement {
    sid       = "PassExecutionRolesToLambda"
    actions   = ["iam:PassRole"]
    resources = ["arn:aws:iam::${local.tck_account}:role/ci-*"]
    condition {
      test     = "StringEquals"
      variable = "iam:PassedToService"
      values   = ["lambda.amazonaws.com"]
    }
  }
  statement {
    # artifact bucket, storage-trigger buckets, @Bucket buckets, the issuer bucket of the
    # authentication test (ci-*cloudhopper-tck-issuer-<account>), the pre-existing test bucket
    sid     = "Buckets"
    actions = ["s3:*"]
    resources = [
      "arn:aws:s3:::ci-*", "arn:aws:s3:::ci-*/*",
      "arn:aws:s3:::dukehoff-cloudhopper-tck-*", "arn:aws:s3:::dukehoff-cloudhopper-tck-*/*",
    ]
  }
  statement {
    sid     = "Queues" # trigger queues, @Queue queues and the pre-existing test queue
    actions = ["sqs:*"]
    resources = [
      "arn:aws:sqs:${local.region_arn}:ci-*",
      "arn:aws:sqs:${local.region_arn}:dukehoff-cloudhopper-tck-*",
    ]
  }
  statement {
    sid = "Tables" # @Table, and the connections of push channels (TTL)
    actions = [
      "dynamodb:CreateTable", "dynamodb:DeleteTable", "dynamodb:DescribeTable", "dynamodb:UpdateTable",
      "dynamodb:DescribeContinuousBackups", "dynamodb:DescribeTimeToLive", "dynamodb:UpdateTimeToLive",
      "dynamodb:ListTagsOfResource", "dynamodb:TagResource", "dynamodb:UntagResource",
    ]
    resources = ["arn:aws:dynamodb:${local.region_arn}:table/ci-*"]
  }
  statement {
    # @Secret: the TCK stores the value, the deployment grants read access; the key of push
    # channels is a secret the deployment creates
    sid = "Secrets"
    actions = [
      "secretsmanager:CreateSecret", "secretsmanager:DeleteSecret", "secretsmanager:DescribeSecret",
      "secretsmanager:GetResourcePolicy", "secretsmanager:PutSecretValue", "secretsmanager:GetSecretValue",
      "secretsmanager:TagResource", "secretsmanager:ListSecretVersionIds", "secretsmanager:UpdateSecretVersionStage",
    ]
    resources = ["arn:aws:secretsmanager:${local.region_arn}:secret:ci-*"]
  }
  statement {
    sid = "ConfigParameters" # the TCK's parameter /<prefix>cloudhopper-tck/greeting
    actions = [
      "ssm:PutParameter", "ssm:GetParameter", "ssm:GetParameters", "ssm:DeleteParameter",
      "ssm:AddTagsToResource", "ssm:ListTagsForResource",
    ]
    resources = ["arn:aws:ssm:${local.region_arn}:parameter/ci-*"]
  }
  statement {
    sid       = "Schedules"
    actions   = ["events:*"]
    resources = ["arn:aws:events:${local.region_arn}:rule/ci-*"]
  }
  statement {
    sid       = "HttpApis" # API Gateway ARNs carry ids, not names; includes the JWT authorizers
    actions   = ["apigateway:*"]
    resources = ["arn:aws:apigateway:${local.tck_region}::/*"]
  }
  statement {
    sid       = "FunctionLogs"
    actions   = ["logs:*"]
    resources = ["arn:aws:logs:${local.region_arn}:log-group:/aws/lambda/ci-*"]
  }
  statement {
    # the metrics test reads the Cloudhopper namespace; CloudWatch metrics have no resource ARNs
    sid       = "ReadOnly"
    actions   = ["logs:DescribeLogGroups", "tag:GetResources", "s3:ListAllMyBuckets", "cloudwatch:GetMetricStatistics"]
    resources = ["*"]
  }
}

resource "aws_iam_role_policy" "tck_runner" {
  name   = "tck-runner"
  role   = aws_iam_role.tck_runner.id
  policy = data.aws_iam_policy_document.tck_runner.json
}

# --- Daily leftover check: read-only ---

data "aws_iam_policy_document" "tck_leftovers_trust" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:aud"
      values   = ["sts.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["${var.tck_repository_subject}:ref:refs/heads/main"] # schedule and dispatch run on main
    }
  }
}

resource "aws_iam_role" "tck_leftovers" {
  name               = "cloudhopper-tck-leftovers"
  description        = "Assumed by the dukehoff-cloudhopper leftover check to list TCK resources (read-only)"
  assume_role_policy = data.aws_iam_policy_document.tck_leftovers_trust.json
}

resource "aws_iam_role_policy" "tck_leftovers" {
  name = "tck-leftovers"
  role = aws_iam_role.tck_leftovers.id
  policy = jsonencode({
    Version   = "2012-10-17"
    Statement = [{ Effect = "Allow", Action = ["tag:GetResources"], Resource = "*" }]
  })
}

output "tck_runner_role_arn" {
  description = "Repository variable AWS_TCK_ROLE_ARN"
  value       = aws_iam_role.tck_runner.arn
}

output "tck_leftovers_role_arn" {
  description = "Repository variable AWS_LEFTOVERS_ROLE_ARN"
  value       = aws_iam_role.tck_leftovers.arn
}
