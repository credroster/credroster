variable "keycloak_url" {
  type    = string
  default = "http://localhost:8180"
}

variable "admin_user" {
  type    = string
  default = "admin"
}

variable "admin_password" {
  type      = string
  default   = "admin"
  sensitive = true
}

variable "realm" {
  description = "The realm that will be the issuer (the one Credroster signs people in with is fine)."
  type        = string
  default     = "credroster"
}

variable "client_id" {
  type    = string
  default = "workload-test"
}

variable "audience" {
  description = "Credroster's address, as the trust policy's Audience."
  type        = string
  default     = "http://localhost:9091"
}

variable "team" {
  description = "Value of the team claim in the workload's tokens."
  type        = string
  default     = "payments"
}
