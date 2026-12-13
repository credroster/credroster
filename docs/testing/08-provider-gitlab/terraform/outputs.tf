output "settings" {
  description = "What to enter in Admin -> Providers -> GitLab (leave the base URL empty for GitLab.com)."
  value = {
    base_url_for_credroster = var.base_url == "https://gitlab.com/api/v4/" ? "(leave empty)" : trimsuffix(var.base_url, "/")
    project                = gitlab_project.credroster.path_with_namespace
  }
}

output "tokens" {
  description = "The tokens, by what they are for. Paste one as a credential value."
  value       = { for k, t in gitlab_project_access_token.token : k => t.token }
  sensitive   = true
}

output "token_scopes" {
  description = "The scopes each token really has."
  value       = { for k, t in gitlab_project_access_token.token : k => t.scopes }
}
