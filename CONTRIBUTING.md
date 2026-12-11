# Contributing to PulseHook

Thanks for taking an interest. Bug reports, fixes, tests and documentation improvements are all welcome. For a larger
change, please open an issue first so we can agree on the approach before you spend time on it.

## Setup

You need **Java 21** and **Docker** (the integration tests start PostgreSQL, Redis and Kafka with Testcontainers).

```bash
./mvnw test                          # unit tests, no Docker needed
./mvnw verify                        # unit + integration tests (Docker must be running)
./mvnw verify -Dit.test=OutboxIT     # one integration test class
./mvnw test -Dtest=SomeTest#method   # one unit test
```

To run the whole system locally, follow the Quick start in the [README](README.md).

## Ground rules

- **Tests:** unit tests are named `*Test`, integration tests `*IT` (and extend `BaseIntegrationTest`). A behaviour change
  needs a test; a bug fix needs a test that fails without the fix. Run `./mvnw verify` before opening a pull request.
- **Schema changes** are Liquibase changeSets only, added to `liquibase/changelog/migrations/migration-changelog.xml`.
  Never edit the frozen baseline in `initial-schema/`. Hibernate only validates the schema.
- **API documentation:** the OpenAPI spec is generated from the controllers and DTOs (springdoc). When you change a route
  or a request/response shape, update its `@Operation` / `@Schema` annotations and refresh the committed spec:
  `./mvnw verify -Dit.test=OpenApiIT -Dopenapi.out=openapi.yaml`.
- **Configuration** lives in the typed `config/PulseHookProperties` class (prefix `pulsehook.*`, defaults in
  `application.yaml`). Add new settings there instead of scattering `@Value` annotations.
- **Kafka clients** come from `spring.kafka.*` auto-configuration; do not build producer or consumer maps by hand.
- **Never hold a database transaction across an outbound HTTP call.**
- Follow the existing package-by-feature layout and the style of the surrounding code (Lombok, constructor injection).
- Do not commit secrets, `.env` files or generated build output.

## Pull requests

- Keep each pull request focused on one change, with a short imperative title ("Fix retry jitter overflow").
- Describe what changed and why, and how you tested it.
- Make sure CI passes.

## Reporting bugs and security issues

Open an issue with the steps to reproduce, what you expected and what happened, and your environment. For security
problems, follow [SECURITY.md](SECURITY.md) instead of opening a public issue.

## License

By contributing you agree that your contributions are licensed under the [MIT License](LICENSE).
