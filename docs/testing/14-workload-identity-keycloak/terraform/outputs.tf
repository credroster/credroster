output "issuer" {
  description = "The trust policy's Issuer: must match the token's iss exactly."
  value       = "${var.keycloak_url}/realms/${var.realm}"
}

output "audience" {
  value = var.audience
}

output "client_id" {
  value = keycloak_openid_client.workload.client_id
}

output "client_secret" {
  value     = keycloak_openid_client.workload.client_secret
  sensitive = true
}

output "token_endpoint" {
  value = "${var.keycloak_url}/realms/${var.realm}/protocol/openid-connect/token"
}
