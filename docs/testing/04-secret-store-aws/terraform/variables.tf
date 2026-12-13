variable "region" {
  description = "Where the secrets live."
  type        = string
  default     = "eu-west-1"
}

variable "name" {
  description = "Name for the IAM user, role, policy and KMS alias."
  type        = string
  default     = "credroster-test"
}

variable "prefix" {
  description = "The secret name prefix Credroster will be told to use. The policy allows exactly this prefix."
  type        = string
  default     = "credroster-test/"
}
