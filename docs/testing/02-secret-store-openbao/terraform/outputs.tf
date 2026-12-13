output "settings" {
  description = "What to enter in Admin -> Settings -> Secret store."
  value = {
    address       = var.address
    kv_mount      = vault_mount.kv.path
    path_prefix   = var.prefix
    approle_mount = vault_auth_backend.approle.path
    role_id       = vault_approle_auth_backend_role.credroster.role_id
  }
}

output "secret_id" {
  description = "AppRole secret id (sign in with approle)."
  value       = vault_approle_auth_backend_role_secret_id.credroster.secret_id
  sensitive   = true
}

output "token" {
  description = "Limited token (sign in with token)."
  value       = vault_token.credroster.client_token
  sensitive   = true
}
