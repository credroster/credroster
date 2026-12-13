variable "base_url" {
  description = "The Gitea address."
  type        = string
  default     = "http://localhost:3000"
}

variable "password" {
  description = "The password both users have (setup-users.sh sets it)."
  type        = string
  sensitive   = true
  default     = "Passw0rd!x"
}
