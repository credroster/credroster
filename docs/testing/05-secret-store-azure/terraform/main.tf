# What Credroster needs in Azure to keep values in Key Vault: a resource group, a vault, and an app registration with a
# client secret that may get, set, delete and purge secrets (an access policy: Key Vault Secrets Officer cannot purge).
terraform {
  required_version = ">= 1.6"
  required_providers {
    azurerm = {
      source  = "hashicorp/azurerm"
      version = "~> 4.0"
    }
    azuread = {
      source  = "hashicorp/azuread"
      version = "~> 3.0"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.6"
    }
  }
}

provider "azurerm" {
  features {
    key_vault {
      # So terraform destroy removes the vault completely, not into the soft-deleted state.
      purge_soft_delete_on_destroy = true
    }
  }
  subscription_id = var.subscription_id
}

provider "azuread" {}

data "azurerm_client_config" "current" {}

resource "random_string" "suffix" {
  length  = 5
  upper   = false
  special = false
}

resource "azurerm_resource_group" "credroster" {
  name     = "${var.name}-rg"
  location = var.location
}

resource "azurerm_key_vault" "credroster" {
  name                       = "${var.name}-${random_string.suffix.result}" # 3 to 24 characters, globally unique
  location                   = azurerm_resource_group.credroster.location
  resource_group_name        = azurerm_resource_group.credroster.name
  tenant_id                  = data.azurerm_client_config.current.tenant_id
  sku_name                   = "standard"
  soft_delete_retention_days = 7
  purge_protection_enabled   = false # purge protection would make "Purge deleted values" impossible
  rbac_authorization_enabled = false # access policies, below
}

resource "azuread_application" "credroster" {
  display_name = var.name
  owners       = [data.azurerm_client_config.current.object_id]
}

resource "azuread_service_principal" "credroster" {
  client_id = azuread_application.credroster.client_id
  owners    = [data.azurerm_client_config.current.object_id]
}

resource "azuread_application_password" "credroster" {
  application_id = azuread_application.credroster.id
  display_name   = "credroster test"
  end_date       = timeadd(plantimestamp(), "168h") # a week

  lifecycle {
    ignore_changes = [end_date]
  }
}

resource "azurerm_key_vault_access_policy" "credroster" {
  key_vault_id       = azurerm_key_vault.credroster.id
  tenant_id          = data.azurerm_client_config.current.tenant_id
  object_id          = azuread_service_principal.credroster.object_id
  secret_permissions = var.allow_purge ? ["Get", "Set", "Delete", "Purge"] : ["Get", "Set", "Delete"]
}
