# Dependency versions

Checked on 2026-11-22.

| Component | Version | Notes |
|---|---:|---|
| Spring Boot | 4.2.0 | Current stable default on [start.spring.io](https://start.spring.io/). |
| Spring Cloud | 2026.0.0 | Release BOM for Spring Boot 4.2.0; use this release, not the snapshot shown by Initializr. |
| springdoc-openapi | 3.2.1 | Its release notes explicitly target Spring Boot 4.2.x. |
| Resilience4j | 2.4.0 | Only the core `resilience4j-circuitbreaker`, no Spring integration. Version managed by the Spring Cloud BOM. |
| WireMock | 3.13.2 | Tests only. `wiremock-standalone`, so its Jetty and Jackson 2 don't clash with Boot 4. |
| ShedLock | 7.11.0 | Current version shown in the project README. |
| Bucket4j | 8.22.0 | Use the `bucket4j_jdk17-core` artifact for Java 17. |
| RabbitMQ server | 4.4.1 | Installed on the PC, not a Maven library. Needs Erlang 27 to 29 ([matrix](https://www.rabbitmq.com/docs/which-erlang)). Checked on 2026-12-08. |
| Erlang/OTP | 28.5.0.9 | The language RabbitMQ is written in. |

Use the Spring Cloud BOM for Spring Cloud-managed libraries. Keep the separately versioned libraries above in Maven properties so they can be updated in one place.

## Compatibility notes

- The Spring Cloud 2026.0.0 BOM declares Spring Boot 4.2.0.
- Initializr's dependency catalog currently gives its `springdoc-openapi` entry a version range ending before Boot 4.2.0. However, springdoc-openapi 3.2.1 release notes explicitly state that it is built on Boot 4.2.0 and supports the 4.2.x line; use the released 3.2.1 artifact.
- Resilience4j also publishes a `spring-boot4` starter (2.4.0). Not used: the circuit breaker is a few lines of plain Java (task 3.11).

## Sources

- [Spring Initializr metadata](https://start.spring.io/metadata/client) and [generated Maven build](https://start.spring.io/pom.xml?type=maven-build&language=java&bootVersion=4.2.0.RELEASE&dependencies=cloud-gateway)
- [Spring Cloud 2026.0.0 release](https://github.com/spring-cloud/spring-cloud-release/releases/tag/v2026.0.0) and [published BOM](https://repo.maven.apache.org/maven2/org/springframework/cloud/spring-cloud-dependencies/2026.0.0/spring-cloud-dependencies-2026.0.0.pom)
- [springdoc-openapi 3.2.1 release notes](https://github.com/springdoc/springdoc-openapi/releases/tag/v3.2.1)
- [Resilience4j releases](https://github.com/resilience4j/resilience4j/releases)
- [ShedLock README](https://github.com/lukas-krecan/ShedLock/blob/master/README.md)
- [Bucket4j releases](https://github.com/bucket4j/bucket4j/releases)
