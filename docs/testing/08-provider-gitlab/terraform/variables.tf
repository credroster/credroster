variable "base_url" {
  description = "GitLab's API root. https://gitlab.com/api/v4/ for GitLab.com, https://<host>/api/v4/ for self-managed."
  type        = string
  default     = "https://gitlab.com/api/v4/"
}

variable "gitlab_token" {
  description = "A personal access token of yours with the api scope, for Terraform itself (not one Credroster will see)."
  type        = string
  sensitive   = true
}

variable "project_name" {
  type    = string
  default = "credroster-provider-test"
}

variable "token_days" {
  description = "How long the access tokens live. GitLab requires an expiry."
  type        = number
  default     = 7
}
