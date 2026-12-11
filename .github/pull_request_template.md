## What and why

<!-- What does this change, and why is it needed? Link the issue if there is one. -->

## How it was tested

<!-- Tests added or changed, and anything you ran by hand. -->

## Checklist

- [ ] `./mvnw verify` passes locally
- [ ] New behaviour has a test (a bug fix has a test that fails without the fix)
- [ ] Schema changes are a new Liquibase changeSet (the baseline is not edited)
- [ ] New settings are in `PulseHookProperties`, not scattered `@Value`s
- [ ] No secrets, `.env` files or build output are included
