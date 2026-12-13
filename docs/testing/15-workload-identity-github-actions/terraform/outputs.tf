output "trust_policy" {
  description = "What to enter in Admin -> Workloads -> Add trust policy."
  value = {
    issuer    = "https://token.actions.githubusercontent.com"
    audience  = var.credroster_url
    claims    = ["repository=${var.owner}/${github_repository.test.name}", "ref=refs/heads/main"]
    run_it_at = "${github_repository.test.html_url}/actions/workflows/read-credential.yml"
  }
}
