# Keycloak: send SCIM to Credroster

Keycloak's own SCIM support (preview in 26.7, supported in 26.8) is **inbound**: it lets other systems provision users
*into* Keycloak. It does not push users *out* to applications such as Credroster. Outbound SCIM from Keycloak needs a
community extension; a native outbound feature has been proposed but has not shipped
([keycloak/keycloak#53837](https://github.com/keycloak/keycloak/issues/53837)).

This page covers two community extensions. Neither is an official Keycloak project, and neither has been tested
with Credroster yet: try one with a test user before relying on it (see [Check it works](#check-it-works)).

| | [scim-outbound-for-keycloak](https://github.com/shebang-labs/scim-outbound-for-keycloak) (Shebang Labs) | [keycloak-scim-outbound](https://github.com/Termindiego25/keycloak-scim-outbound) (Termin Solutions) |
|---|---|---|
| License | Apache 2.0 | GPL-3.0 |
| Keycloak | 26.6.x, 26.7.x, 26.8.x | 22 and later |
| Configured in | Keycloak's admin REST API (no console page yet) | Admin console: **User Federation** |
| Leavers | Deprovision deactivates (default) or deletes | `Deprovision Action`: `deactivate` (`PATCH active=false`, default) or `delete` |
| Target address | HTTPS only; private addresses blocked; host allowlist | Not restricted in its documentation |
| Install | Release jar with checksum | Build from source with Maven |

Both work with Credroster's SCIM for users. **Leave group sync off**: Credroster does not implement SCIM groups.

For a Credroster on your own machine or network (an `http://` or private address), the Termin Solutions extension is the
one that can reach it. For production, either; the Shebang Labs one is the more conservative about where it may send.

## Before you start

In Credroster: **People and workloads → Provisioning (SCIM) → Generate token**. Note the **SCIM base URL**
(`https://<credroster>/scim/v2`) and the token (shown once). See [SCIM provisioning](scim.md).

Credroster identifies people by email, so every Keycloak user who should be provisioned needs an email address.

## Option A: Shebang Labs `scim-outbound-for-keycloak`

1. **Install** (Keycloak 26.6 to 26.8, Java 21):

   ```
   curl -LO https://github.com/shebang-labs/scim-outbound-for-keycloak/releases/download/v0.1.1/scim-outbound-for-keycloak-0.1.1.jar
   curl -LO https://github.com/shebang-labs/scim-outbound-for-keycloak/releases/download/v0.1.1/scim-outbound-for-keycloak-0.1.1.jar.sha256
   sha256sum -c scim-outbound-for-keycloak-0.1.1.jar.sha256
   cp scim-outbound-for-keycloak-0.1.1.jar /opt/keycloak/sources/
   /opt/keycloak/bin/kc.sh build
   ```

   Check the [releases page](https://github.com/shebang-labs/scim-outbound-for-keycloak/releases) for a newer version.

2. **Start Keycloak** allowing Credroster's host:

   ```
   /opt/keycloak/bin/kc.sh start --optimized --spi-scim-outbound--default--allowed-hosts='credroster.example.com'
   ```

3. **Enable the listener:** realm → **Realm settings → Events → Event listeners** → add `scim-outbound`.

4. **Store the token in Keycloak's vault** (so it is not kept in plain text), for example as `credroster-scim-token`, then
   **create the target** with an admin token that has `manage-realm` in the realm:

   ```
   curl -X POST "https://<keycloak>/admin/realms/<realm>/scim-outbound/targets" \
     -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
     -d '{
           "name": "credroster",
           "baseUrl": "https://<credroster>/scim/v2",
           "auth": { "type": "BEARER", "token": "${vault.credroster-scim-token}" },
           "syncGroups": false
         }'
   ```

5. **Test and reconcile** existing users, using the target's `test` and `reconcile` endpoints described in the
   extension's README (`reconcile?dryRun=true` first to preview).

## Option B: Termin Solutions `keycloak-scim-outbound`

1. **Build and install** (Keycloak 22+, Java 17, Maven 3.8):

   ```
   git clone https://github.com/Termindiego25/keycloak-scim-outbound.git
   cd keycloak-scim-outbound
   mvn clean package
   cp target/keycloak-scim-outbound-*.jar /opt/keycloak/sources/
   /opt/keycloak/bin/kc.sh build
   /opt/keycloak/bin/kc.sh start
   ```

   With the development stack (`docs/dev/docker-compose.deps.yaml`), mount or copy the jar into the Keycloak container's
   `/opt/keycloak/sources/` and restart it.

2. **Configure:** realm → **User Federation → Add source → keycloak-scim-outbound**:

   | Field | Value |
   |---|---|
   | SCIM Base URL | `https://<credroster>/scim/v2` |
   | SCIM Token | the token from Credroster |
   | Filter Group | optional, e.g. `credroster-users`, to provision only that group's members |
   | userName Strategy | `email` |
   | Deprovision Action | `deactivate` (offboards in Credroster and keeps the person as deactivated) |
   | Sync Groups | off |

3. It provisions on later events (registration, profile and email changes, admin changes, group membership when a
   filter group is set). It does not push existing users by itself; add them to the filter group, or edit them, to
   trigger provisioning.

## Check it works

1. In Keycloak, create a test user with an email (in the filter group, for option B).
2. In Credroster, **People and workloads → Users** shows them; **Audit and discovery → Audit log** shows the change by
   **Identity provider (SCIM)**.
3. Add a throwaway credential as that user in Credroster.
4. Deprovision them in Keycloak: delete them, or disable them (check whether your extension treats disabling as
   deprovisioning; it may only send an update).
5. In Credroster, their row shows **Report**: the credential was revoked and the report says the offboarding was started
   by **Identity provider (SCIM)**.

If nothing arrives, check Keycloak's log for the extension's requests, and that Credroster answers
`GET <SCIM base URL>/ServiceProviderConfig` with the token:

```
curl -s -H "Authorization: Bearer $SCIM_TOKEN" https://<credroster>/scim/v2/ServiceProviderConfig
```
