# Creates a private GitLab project and several project access tokens with different scopes, so each way a token can
# be judged (exact scopes, extra scope, wrong scope, a second token to replace the first) can be tested without
# clicking through GitLab. Works on GitLab.com and self-managed GitLab.
terraform {
  required_version = ">= 1.6"
  required_providers {
    gitlab = {
      source  = "gitlabhq/gitlab"
      version = "~> 17.0"
    }
  }
}

provider "gitlab" {
  base_url = var.base_url
  token    = var.gitlab_token
}

locals {
  expires_at = formatdate("YYYY-MM-DD", timeadd(plantimestamp(), "${var.token_days * 24}h"))
  tokens = {
    # The spec in the scenario asks for exactly read_api.
    exact       = ["read_api"]
    exact_two   = ["read_api"]
    extra_scope = ["read_api", "read_repository"]
    wrong_scope = ["read_repository"]
  }
}

resource "gitlab_project" "credroster" {
  name                   = var.project_name
  description            = "Credroster GitLab provider test"
  visibility_level       = "private"
  initialize_with_readme = true
}

resource "gitlab_project_access_token" "token" {
  for_each     = local.tokens
  project      = gitlab_project.credroster.id
  name         = "credroster-test-${replace(each.key, "_", "-")}"
  access_level = "reporter"
  scopes       = each.value
  expires_at   = local.expires_at

  lifecycle {
    ignore_changes = [expires_at]
  }
}
