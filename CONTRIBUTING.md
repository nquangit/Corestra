# Contributing to Corestra

Thank you for your interest in contributing to Corestra.

This project follows a centralized development model. Community contributions are welcome, while the official project direction and release process remain under the control of its maintainers.

## Contribution Process

1. Fork the official repository.
2. Create a dedicated development branch.
3. Implement your changes.
4. Add or update relevant tests and documentation.
5. Ensure all existing tests pass.
6. Submit a pull request to the official repository.

## Workflow

- **Issues first.** Every change starts from an issue. Bugs use the *Bug report* template; ideas use *Feature request / idea* and get the `idea` label until someone picks them up. Comment on an issue before starting large work.
- **No direct pushes to `main`.** Work on a branch named `<type>/<issue>-<short-name>`, for example `feat/12-qr-decode` or `fix/34-session-scope`. Types: `feat`, `fix`, `docs`, `refactor`, `test`, `chore`.
- **One topic per pull request.** Link the issue in the description (`Closes #12`). CI (`mvn clean verify` plus the shaded JAR check) must pass before merge.
- **Releases** are tagged `vX.Y.Z` on `main` by maintainers after merge.

## Build and Test

Java 21 and Maven:

```bash
mvn test                                 # all tests
mvn test -Dtest=FlowEngineTest           # one class
mvn package                              # target/corestra-*-all.jar, load it into Burp
```

- Write the failing test first. Domain packages (`flow`, `http`, `integration`, `session`, `access`) are testable without Burp.
- Check Montoya API signatures with `javap` against the Montoya jar in `~/.m2` before using them.
- [AGENTS.md](AGENTS.md) describes the architecture and UI conventions.
- User-visible changes update [USAGE.md](USAGE.md) and the matching `guides/` page. The wiki keeps English and Vietnamese (`VI-`) pages in sync.

## Contribution Guidelines

- Keep changes focused and maintainable.
- Follow the project's coding standards and architecture.
- Provide clear commit messages.
- Explain the purpose and impact of your changes.
- Avoid unrelated modifications.
- Disclose any third-party code or dependencies introduced by your contribution.
- Do not include credentials, secrets, confidential information, or unauthorized proprietary code.

## Licensing Requirements

All contributions must comply with:

- [Restricted Source Contribution License](LICENSE)
- [Contributor License Agreement](CLA.md)

Forking and modifying the repository for contribution purposes is permitted.

Independent releases, unauthorized redistribution, commercial exploitation, and reuse of the project's protected code in other products are not permitted under the project license.

## Contributor License Agreement

All contributors must explicitly accept the Contributor License Agreement before their contributions can be merged.

## Project Governance

Project maintainers reserve the right to accept, reject, request changes to, or remove contributions.

Official releases are managed exclusively by authorized maintainers.

## Contact

For licensing, contribution, or collaboration inquiries:

nquangit@duck.com
