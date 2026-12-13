# 22. The `credroster` CLI

A person reads their own credentials from a terminal with the CLI. This checks logging in (to a file and to the OS
keychain), listing, reading, running a program with its credentials, templates, files, and every refusal. Reading with a
workload's OIDC token is in [14-workload-identity-keycloak](../14-workload-identity-keycloak/README.md) step 2. The
guide is [reading credentials from a terminal or a pipeline](../../guide/tasks/cli.md).

## Setup

- [10-exchange-tokens](../10-exchange-tokens/README.md) setup: alice has Active credentials for `local-api`
  (`good-alice-1`) and `other-api` (`good-alice-2`).
- Build the CLI: `cd cli && mise exec -- go build -o /tmp/credroster ./cmd/credroster`, and use `/tmp/credroster` below
  (written `credroster`).
- As alice open **Tokens → Create a token**: application `laptop-cli`, may read **Local API** only, 1 hour. Keep the
  value in a file: `umask 077; pbpaste > /tmp/cst` (or paste it into the file with an editor).

```
export CREDROSTER_CONFIG=/tmp/credroster-login.json
unset CREDROSTER_TOKEN CREDROSTER_URL
```

## Steps

1. **Log in.** `credroster login --url http://localhost:9091 --store file` and paste the token at the prompt.
   **Expect:** the token is not echoed; "Logged in … may read 1 spec"; `ls -l /tmp/credroster-login.json` shows
   `-rw-------`.
2. **A wrong token is not saved.** `echo cst_nope | CREDROSTER_CONFIG=/tmp/x.json credroster login --url http://localhost:9091`.
   **Expect:** exit 1, "not saved: Credroster did not accept the token"; `/tmp/x.json` does not exist.
3. **List.** `credroster ls`.
   **Expect:** one row, `local-api`, `AVAILABLE yes`.
4. **Read.** `credroster get local-api | od -c | tail -2`.
   **Expect:** `good-alice-1` with no trailing newline. Run `credroster get local-api` bare: the value on its own line
   and a warning on stderr.
5. **Run a program.**

   ```
   credroster run local-api=API_KEY -- sh -c 'echo "${#API_KEY} chars, token: ${CREDROSTER_TOKEN:-not passed}"; exit 4'; echo "exit $?"
   ```

   **Expect:** `12 chars, token: not passed`, then `exit 4`. Nothing else is printed.
6. **A dotenv file.**

   ```
   printf 'API_KEY=credroster://local-api\nPORT=8080\n' > /tmp/app.env
   credroster run --config /tmp/app.env -- sh -c 'echo "$PORT ${#API_KEY}"'
   ```

   **Expect:** `8080 12`.
7. **No shadowing.** `API_KEY=x credroster run local-api=API_KEY -- true`.
   **Expect:** exit 1, "API_KEY is already set … --override". With `--override` it runs.
8. **A spec the token does not cover.** `credroster get other-api`.
   **Expect:** exit 1, `this token may not read "other-api"`. `credroster run local-api other-api -- touch /tmp/ran`
   fails the same way and `/tmp/ran` is not created.
9. **An unknown key.** `credroster get no-such-spec`.
   **Expect:** the same `this token may not read "no-such-spec"` as step 8, so a token cannot tell which keys exist.
10. **No active credential.** Create a second token for both specs, revoke alice's Other API credential, then
    `CREDROSTER_TOKEN=<that token> credroster run --all -- env | grep -E 'LOCAL_API|OTHER_API'`.
    **Expect:** only `LOCAL_API=good-alice-1`; stderr says "skipping other-api: no active credential".
11. **Audited.** As admin open **Audit and discovery → Audit log**.
    **Expect:** `CREDENTIAL_READ` entries for steps 4–6 under application `laptop-cli` and alice; on alice's
    **Credentials** page, Local API is used by `laptop-cli`.
12. **Plain HTTP elsewhere is refused.** `CREDROSTER_TOKEN=cst_x credroster ls --url http://credroster.example.com`.
    **Expect:** "refusing to send a token over plain HTTP", and no request is made. Without `CREDROSTER_TOKEN` the
    saved token is not used for another address: "no token".
13. **A template.**

    ```
    printf 'key: {{ credroster://local-api }}\nport: 8080\n' > /tmp/app.tmpl
    credroster inject -i /tmp/app.tmpl -o /tmp/app.yaml; ls -l /tmp/app.yaml; cat /tmp/app.yaml
    ```

    **Expect:** `-rw-------`, `key: good-alice-1` and `port: 8080`.
14. **A file and the GitHub format.** `credroster env local-api --format dotenv --out /tmp/app.env2` gives a `0600` file
    with `LOCAL_API="good-alice-1"`. `GITHUB_ACTIONS=true GITHUB_ENV=/tmp/ghenv credroster env local-api --format github-env`
    prints `::add-mask::good-alice-1` on stderr, nothing on stdout, and `/tmp/ghenv` holds a `LOCAL_API<<CREDROSTER_…`
    block.
15. **The OS keychain.** On a desktop (macOS, Windows, or Linux with `secret-tool`):
    `CREDROSTER_CONFIG=/tmp/kc.json credroster login --url http://localhost:9091` and paste the token.
    **Expect:** "saved in the … keychain"; `/tmp/kc.json` has `"store": "keychain"` and no token; `credroster get
    local-api` with the same `CREDROSTER_CONFIG` works; `logout` removes the keychain entry (on Linux
    `secret-tool lookup service credroster-cli account http://localhost:9091` then prints nothing).
16. **Revoke.** Revoke `laptop-cli` on **Tokens**, then `credroster ls`.
    **Expect:** exit 1, "Credroster did not accept the token". `credroster logout` deletes the login file.

## Cleanup

Revoke the tokens, and delete `/tmp/cst`, `/tmp/credroster-login.json`, `/tmp/kc.json`, `/tmp/app.env`, `/tmp/app.env2`,
`/tmp/app.tmpl`, `/tmp/app.yaml` and `/tmp/ghenv`.
