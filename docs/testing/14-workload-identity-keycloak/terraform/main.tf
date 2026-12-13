# Makes the local Keycloak an OIDC issuer for a pretend workload: a client with a service account (the workload's
# identity), whose tokens carry Credroster's address as audience and fixed claims team=payments and env=prod that a trust
# policy can require. Other clients in the realm are not touched.
terraform {
  required_version = ">= 1.6"
  required_providers {
    keycloak = {
      source  = "keycloak/keycloak"
      version = "~> 5.0"
    }
  }
}

provider "keycloak" {
  url       = var.keycloak_url
  client_id = "admin-cli"
  username  = var.admin_user
  password  = var.admin_password
  realm     = "master"
}

data "keycloak_realm" "realm" {
  realm = var.realm
}

resource "keycloak_openid_client" "workload" {
  realm_id                     = data.keycloak_realm.realm.id
  client_id                    = var.client_id
  name                         = "Credroster workload identity test"
  enabled                      = true
  access_type                  = "CONFIDENTIAL"
  service_accounts_enabled     = true
  standard_flow_enabled        = false
  direct_access_grants_enabled = false
}

# The token's audience: Credroster's address (what the trust policy's Audience field holds).
resource "keycloak_openid_audience_protocol_mapper" "audience" {
  realm_id                 = data.keycloak_realm.realm.id
  client_id                = keycloak_openid_client.workload.id
  name                     = "credroster-audience"
  included_custom_audience = var.audience
  add_to_access_token      = true
  add_to_id_token          = false
}

resource "keycloak_openid_hardcoded_claim_protocol_mapper" "team" {
  realm_id            = data.keycloak_realm.realm.id
  client_id           = keycloak_openid_client.workload.id
  name                = "team"
  claim_name          = "team"
  claim_value         = var.team
  claim_value_type    = "String"
  add_to_access_token = true
  add_to_id_token     = false
  add_to_userinfo     = false
}

resource "keycloak_openid_hardcoded_claim_protocol_mapper" "env" {
  realm_id            = data.keycloak_realm.realm.id
  client_id           = keycloak_openid_client.workload.id
  name                = "env"
  claim_name          = "env"
  claim_value         = "prod"
  claim_value_type    = "String"
  add_to_access_token = true
  add_to_id_token     = false
  add_to_userinfo     = false
}
