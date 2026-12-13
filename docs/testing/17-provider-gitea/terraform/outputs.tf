output "settings" {
  description = "What to enter in Admin -> Providers -> Gitea."
  value = {
    base_url = var.base_url
  }
}

output "tokens" {
  description = "The tokens, by what they are for. Paste one as a credential value."
  value = merge(
    { for k, t in gitea_token.alice : "alice_${k}" => t.token },
    { bob = gitea_token.bob.token },
  )
  sensitive = true
}
