# Security policy

Credroster holds credentials, so we take reports seriously and answer them quickly.

## Reporting a vulnerability

Report it privately, never in a public issue or discussion:

- **GitHub:** [report a vulnerability](https://github.com/credroster/credroster/security/advisories/new) (private
  vulnerability reporting), or
- **Email:** <security@credroster.io>

Say what is affected (version or commit), how to reproduce it, and what it allows. Do not include real credentials.

| What | When |
|---|---|
| We confirm we received it | within 3 working days |
| We say whether it is a vulnerability and how severe | within 10 working days |
| A fix, or a date for one | depends on severity; we keep you informed |

We credit reporters in the advisory unless you ask us not to.

## Threat model

[docs/guide/threat-model.md](docs/guide/threat-model.md) says what Credroster holds, who can read what, what an attacker
gets from each part of a deployment, and the gaps that are known and not fixed yet.

## Supported versions

Credroster is early: fixes go into the latest release and `main` only.

## Scope

This repository (the server and the web app), and the CLI, CI integrations and Terraform provider in the other
repositories in the `credroster` GitHub organization. Issues in a dependency go to that project, but tell us too if
Credroster is exposed.
