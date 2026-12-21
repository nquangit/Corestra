# Corestra

Corestra is a Burp Suite extension (Montoya API) for multi-step HTTP work: reusable request flows, project-wide
session handling and actor-isolated access-control testing.

- **Flowise**: capture requests from anywhere in Burp into flows, extract values (header, cookie, JSON path, regex,
  body, status) into variables and inject them into later steps; If/Then rules (retry, sleep, break, run another flow),
  target rules, per-step auto triggers on live traffic.
- **Manual Testing**: editable request templates with `{{var}}` placeholders, run as one or more actors (lanes) side
  by side, with breakpoints and response compare.
- **Authentication**: Auth Providers (login/refresh/validate flows) and per-actor Auth Profiles; the **Session
  Handler** keeps sessions fresh on live Burp traffic (scoped injection, live extraction, re-login and resend).
- **Access Testing**: authorization matrices across actors, setup/teardown, race runs, evaluation, evidence, findings.
- **Rail views** (right edge): **Watch** (before/after state probes), **Global Retry** (resend rate-limited or failing
  responses), **Log** (what Corestra did and why), **Sessions** (quick switches). Ctrl+Alt+K opens the command palette.

## Install

Download `corestra-<version>-all.jar` from [Releases](https://github.com/nquangit/Corestra/releases) and add it in
Burp under **Extensions → Installed → Add** (type Java). Built against Montoya API 2026.7: use a current Burp Suite release.

## Documentation

- [Usage guide](USAGE.md): every screen and option.
- [Wiki](https://github.com/nquangit/Corestra/wiki) ([Getting started](https://github.com/nquangit/Corestra/wiki/Getting-Started), [FAQ](https://github.com/nquangit/Corestra/wiki/FAQ)), in English and Vietnamese.
- [guides/](guides/): feature guides in Vietnamese (Access Testing, Session Handler, Manual Testing, Global Retry, …).

## Build

Java 21 and Maven; the Montoya API version is `montoya.version` in `pom.xml`.

```bash
mvn clean verify   # tests, JaCoCo report (target/site/jacoco/index.html), target/corestra-<version>-all.jar
```

Load `target/corestra-<version>-all.jar` into Burp. Contributor notes: [CLAUDE.md](CLAUDE.md) (quick reference) and
[AGENTS.md](AGENTS.md).

## License

Copyright (c) 2026 nquangit. All rights reserved.

Corestra is distributed under the **Restricted Source Contribution License (RSCL-1.0)**.

This is a source-available project, not an open-source project under the Open Source Initiative definition.

Viewing, studying, and modifying the source code for authorized contribution purposes is permitted.

Independent releases, unauthorized redistribution, commercial exploitation, and reuse of the project's protected code in other products are prohibited unless expressly authorized.

See [LICENSE](LICENSE) for the complete terms.

## Contributing

Community contributions are welcome.

Please read [CONTRIBUTING.md](CONTRIBUTING.md) and [CLA.md](CLA.md) before submitting a pull request.

For additional licensing permissions, contact nquangit@duck.com.
