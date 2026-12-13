variable "project_id" {
  description = "The project the secrets live in. Use a throwaway project."
  type        = string
}

variable "region" {
  description = "Default region for the provider (secrets use automatic replication, so this does not place them)."
  type        = string
  default     = "europe-west1"
}

variable "name" {
  description = "Service account id (6 to 30 characters: lowercase letters, digits, dashes)."
  type        = string
  default     = "credroster-test"
}

variable "use_admin_role" {
  description = "Grant roles/secretmanager.admin instead of a custom role with the documented minimum."
  type        = bool
  default     = false
}
