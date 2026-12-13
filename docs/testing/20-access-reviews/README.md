# 20. Access reviews

Checks that an admin can ask owners whether they still need their credentials, that owners answer from their
credentials page, and that the deadline revokes or flags what nobody answered for, with the outcome kept.

## Setup

- [00-environment](../00-environment/README.md), [09-provider-api-key](../09-provider-api-key/README.md) (spec
  `Local API`), WireMock loaded.
- Optional, to see the emails: [19-notifications](../19-notifications/README.md)'s Mailpit and email settings.
- As alice add `good-review-1` for Local API, and create an exchange token `nightly-report` for it. Read the credential
  once with the token.
- As bob add `good-review-2` for Local API.
- As admin create an identity `deployer` and add `good-review-3` for Local API on its page.

## Steps

1. **Start, flagging.** As admin, **Audit and discovery → Access reviews → Start a review**: name `Flag test`, all credentials,
   deadline tomorrow, **Flagged**.
   **Expect:** the form says 3 credentials held by 3 owners, 1 of them an identity's. After starting, the review's page
   lists alice, bob and deployer, none answered; the admin sees a notice; alice and bob get an email (with Mailpit).
2. **A second review over the same credentials.** Try to start another review of the `apikey` source.
   **Expect:** refused, naming `Flag test`.
3. **Owner confirms.** As alice, open Credentials.
   **Expect:** a banner "1 credential to review by …". **Review** shows Local API, read by `nightly-report`.
   Choose **Still needed**; the banner goes.
4. **Admin answers for an identity and for a person.** As admin on the review, **Answer** deployer's item, **Still
   needed**. Then **Answer** bob's item with no note.
   **Expect:** deployer's is confirmed. Bob's is refused until a note is given; with "on leave", it is confirmed and
   shows "admin for the owner" with the note.
5. **Close now.** On `Flag test`, choose **Close now**.
   **Expect:** closed; nothing flagged (everyone answered); the outcome counts 3 confirmed.
6. **Start, revoking.** Start `Revoke test` over all credentials, deadline tomorrow, **Revoked**.
   **Expect:** a red warning that up to 3 credentials could be revoked.
7. **Owner revokes.** As bob, **Review → Revoke**.
   **Expect:** the confirmation says it is revoked in Credroster and at the source where possible. Bob's credential is
   revoked and the item shows revoked.
8. **The deadline.** Leave alice's and deployer's unanswered and **Close now** (or wait for the deadline).
   **Expect:** both revoked at the deadline by "Access review" (Audit page: `CREDENTIAL_REVOKED` by that account);
   the outcome lists alice's Local API first as revoked while `nightly-report` was still reading it, and alice and
   deployer as not answering. The admin notice for the start is gone and a closed notice appears.
9. **Flagged credential.** As alice add `good-review-4` (her earlier value was revoked in step 8). Start `Flag again`
   (all credentials, **Flagged**) and close it without answering. **Expect:** alice's Local API shows "flagged in Flag
   again" on her credentials page, and is still active.
10. **Cancel.** Start `Cancel test`; as alice confirm; as admin **Cancel review**.
    **Expect:** cancelled; alice's answer stands; the rest show cancelled; nothing was revoked.

## Clean up

Nothing to remove: reviews are kept by design.
