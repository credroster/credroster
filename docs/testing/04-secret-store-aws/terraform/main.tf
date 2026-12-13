# What Credroster needs in an AWS account to keep values in Secrets Manager: an IAM user with an access key (for the
# "access-key" sign-in), a role the user may assume (for "Role to assume"), a customer managed KMS key (for "KMS key"),
# and one policy that allows exactly the secrets under the name prefix.
terraform {
  required_version = ">= 1.6"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.0"
    }
  }
}

provider "aws" {
  region = var.region
}

data "aws_caller_identity" "current" {}

locals {
  secrets_arn = "arn:aws:secretsmanager:${var.region}:${data.aws_caller_identity.current.account_id}:secret:${var.prefix}*"
}

resource "aws_kms_key" "credroster" {
  description             = "Credroster test: encrypts the values it keeps in Secrets Manager"
  deletion_window_in_days = 7
  enable_key_rotation     = true
}

resource "aws_kms_alias" "credroster" {
  name          = "alias/${var.name}"
  target_key_id = aws_kms_key.credroster.key_id
}

data "aws_iam_policy_document" "credroster" {
  statement {
    sid = "Secrets"
    actions = [
      "secretsmanager:CreateSecret",
      "secretsmanager:PutSecretValue",
      "secretsmanager:GetSecretValue",
      "secretsmanager:DeleteSecret",
      "secretsmanager:TagResource",
    ]
    resources = [local.secrets_arn]
  }
  statement {
    sid       = "Kms"
    actions   = ["kms:Encrypt", "kms:Decrypt", "kms:GenerateDataKey"]
    resources = [aws_kms_key.credroster.arn]
  }
}

resource "aws_iam_policy" "credroster" {
  name   = var.name
  policy = data.aws_iam_policy_document.credroster.json
}

# Sign in with an access key.
resource "aws_iam_user" "credroster" {
  name          = var.name
  force_destroy = true
}

resource "aws_iam_user_policy_attachment" "credroster" {
  user       = aws_iam_user.credroster.name
  policy_arn = aws_iam_policy.credroster.arn
}

resource "aws_iam_access_key" "credroster" {
  user = aws_iam_user.credroster.name
}

# A role carrying the same permissions, which the user may assume: tests "Role to assume".
data "aws_iam_policy_document" "trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "AWS"
      identifiers = [aws_iam_user.credroster.arn]
    }
  }
}

resource "aws_iam_role" "credroster" {
  name               = "${var.name}-role"
  assume_role_policy = data.aws_iam_policy_document.trust.json
}

resource "aws_iam_role_policy_attachment" "credroster" {
  role       = aws_iam_role.credroster.name
  policy_arn = aws_iam_policy.credroster.arn
}

# The user may only assume the role; with the role you test that the role's permissions are what is used.
data "aws_iam_policy_document" "assume" {
  statement {
    actions   = ["sts:AssumeRole"]
    resources = [aws_iam_role.credroster.arn]
  }
}

resource "aws_iam_user_policy" "assume" {
  name   = "assume-${var.name}-role"
  user   = aws_iam_user.credroster.name
  policy = data.aws_iam_policy_document.assume.json
}
