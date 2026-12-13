# Creates Gitea access tokens with chosen scopes for two users, so each way a token can be judged can be tried without
# clicking through Gitea. Gitea tokens are made as the user who signs in to the provider, so there is one provider block
# per user. The users come from ../setup-users.sh.
terraform {
  required_version = ">= 1.6"
  required_providers {
    gitea = {
      source  = "go-gitea/gitea"
      version = "~> 0.7"
    }
  }
}

provider "gitea" {
  base_url = var.base_url
  username = "alice"
  password = var.password
}

provider "gitea" {
  alias    = "bob"
  base_url = var.base_url
  username = "bob"
  password = var.password
}

locals {
  alice_tokens = {
    # Can read the account: Credroster records whose it is.
    full = ["all"]
    # The minimum that still lets Credroster see the account.
    read_user = ["read:user"]
    # Valid, but cannot read the account: Credroster cannot tell whose it is.
    repo_only = ["read:repository"]
    # A second token of the same user, for replacing a value.
    full_two = ["all"]
  }
}

resource "gitea_token" "alice" {
  for_each = local.alice_tokens
  name     = "credroster-test-${replace(each.key, "_", "-")}"
  scopes   = each.value
}

# Another account, to see the "one account per provider" rule.
resource "gitea_token" "bob" {
  provider = gitea.bob
  name     = "credroster-test-bob"
  scopes   = ["all"]
}
