output "settings" {
  description = "What to enter in Admin -> Settings -> Secret store -> Azure Key Vault."
  value = {
    vault_url = azurerm_key_vault.credroster.vault_uri
    tenant_id = data.azurerm_client_config.current.tenant_id
    client_id = azuread_application.credroster.client_id
    vault     = azurerm_key_vault.credroster.name
  }
}

output "client_secret" {
  value     = azuread_application_password.credroster.value
  sensitive = true
}
