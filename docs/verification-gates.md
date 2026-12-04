# Creator verification and payout account gates

## Review requirements

For this first identity gate, an individual can verify with a NIN, driver's
licence, or voter's card through VerifyMe. A business or NGO can verify its CAC
registration. `POST /api/v1/verification` creates a pending request;
`POST /api/v1/verification/{requestId}/check` sends the applicant's identification
details to VerifyMe. A conclusive match approves the request and records the
registry name for payout matching. A mismatch or unavailable provider leaves it
pending, and the applicant can retry the check. Neither route asks for cause
evidence, biometrics, or bank details.

For an individual, the check body contains `identityType` (`NIN`,
`DRIVERS_LICENSE`, or `VOTERS_CARD`), `identityNumber`, `firstName`, `lastName`,
and `dateOfBirth` in ISO format. NIN and driver's licence approval requires the
provider's first-name, last-name, and date-of-birth match flags. The documented
voter-card response contains only names; its approval checks those names. For a
business, the body contains `cacType` (`LIMITED_COMPANY` or `BUSINESS_NAME`) and
`registeredName`; the request's `registrationNumber` is sent to CAC. For an NGO,
the CAC type is `INCORPORATED_TRUSTEE` and only `registeredName` is needed in the
check body. CAC approval requires `ACTIVE` status and an exact name match after
case, spaces, and punctuation are normalized. The response includes
`providerCheckStatus` (`NOT_CHECKED`, `MATCHED`, `NOT_MATCHED`, or `UNAVAILABLE`).
Raw ID numbers and registry payloads are not stored on the request.
At most five conclusive failed checks are allowed per request; provider outages
do not consume an attempt. After that, the applicant can upload the ID or CAC
document for manual review.

Example individual check body:

```json
{
  "identityType": "NIN",
  "identityNumber": "10000000001",
  "firstName": "John",
  "lastName": "Doe",
  "dateOfBirth": "1944-04-04"
}
```

Example business request body for `POST /api/v1/verification`:

```json
{"type":"BUSINESS","registrationNumber":"11000011"}
```

Then check the pending request with:

```json
{"cacType":"LIMITED_COMPANY","registeredName":"Test Company"}
```

The VerifyMe secret key is configured as `VERIFYME_SECRET_KEY`. Without it,
checks report `UNAVAILABLE` and the document review route stays open. The test
key only matches VerifyMe's documented test personas; production responses and
the CAC incorporated-trustee type need live confirmation before launch.

The manual review route remains available. An individual request needs a
`GOVERNMENT_ID` document; a business or NGO request needs a
`BUSINESS_REG_CERT`. Approval without the relevant document returns a conflict.
Campaign-specific evidence belongs to a separate campaign review decision.

For manual approval, the admin reads the identity or registration evidence and
supplies the legal account holder name when calling
`POST /api/v1/verification/admin/requests/{requestId}/approve`:

```json
{"verifiedPayoutName":"NAME ON REVIEWED DOCUMENTS"}
```

The name is stored on the approved request with the reviewing admin and time.
It is separate from the user's editable profile name. Older approved requests
without a name cannot link a payout account until an admin records one through
`PUT /api/v1/verification/admin/requests/{requestId}/payout-name` with the same
body. Older requests missing evidence may upload it before the name is recorded.
The backfill endpoint enforces the document requirements too.

## Bank account

After creator approval, `PUT /api/v1/payouts/bank-account` asks the gateway for
the account holder name. Names match case insensitively with punctuation and
word order ignored. Missing or extra name parts do not match. A mismatch leaves
the existing account unchanged. If the gateway cannot answer, the account can
be saved for later rechecking but remains unverified.

`GET /api/v1/payouts/quote` reports `canWithdraw: false` for an unverified or
unmatched account. `POST /api/v1/payouts` refuses it before reserving money.
Relinking is refused while a withdrawal is open so its destination cannot
change during dispatch.

## Remaining policy decision

The current creator verification request is not linked to a campaign. Its
supporting document type therefore cannot be checked against a particular
campaign category. Whether cause evidence belongs to each campaign review or
only the first creator verification must be decided before that gate is added.
