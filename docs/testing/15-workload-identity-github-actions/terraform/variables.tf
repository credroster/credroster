variable "github_token" {
  description = "A GitHub token of yours that may create repositories, actions variables and files (classic: repo; fine-grained: Administration, Variables and Contents write). For Terraform only."
  type        = string
  sensitive   = true
}

variable "owner" {
  description = "The user or organization that will own the test repository."
  type        = string
}

variable "repository" {
  type    = string
  default = "credroster-oidc-test"
}

variable "credroster_url" {
  description = "Credroster's address as GitHub's runners reach it: public, https. A tunnel works (see the README)."
  type        = string
}

variable "spec_key" {
  description = "The key of the spec the workflow reads."
  type        = string
  default     = "local-api"
}
