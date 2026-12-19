# Build ethip-java-client and report issues

## Build from source

You need JDK 21 or later and Maven 3.9 or later.

1. Clone `ethip-java-common`, `ethip-java-client` and `ethip-java-server` into the same parent directory.
2. In `ethip-java-common`, run `mvn -B install`.
3. In `ethip-java-client`, run `mvn -B install`.

The build compiles the code, runs the tests, measures the test coverage and runs SpotBugs. A failure in one of
these steps stops the build.

## Run the tests

Run `mvn -B verify` in the repository.

- The tests do not need a network. They use the loopback interface only.
- The test data is in the test directories. Do not edit these files: the next release replaces them.
- Some tests check project records that are not part of the source release. The build reports them as skipped.

## Find your way

Read [Architecture](docs/explanation/architecture.md): packages, threads, the life of a request and how to add a
service. The layout of the repository:

| Path | Content |
|---|---|
| `src/main/java` | the library |
| `src/test/java` | tests; the `docs.examples` package holds the examples of the documentation |
| `docs/` | public documentation |
| `config/` | rules of the static analysis |

To run one test class: `mvn -B test -Dtest=EthipClientTest -Dsurefire.failIfNoSpecifiedTests=false`.

## Report a bug or ask for a feature

Open an issue in the GitHub repository. For a bug, give:

1. The version of the library and of Java.
2. What you did, what you expected and what happened.
3. The device or software at the other end, and a packet capture if you have one. Remove site data, such as
   addresses and tag names.

When the other end does not follow the protocol, turn on `anomalyReports(true)` and use the issue form "Protocol
anomaly". The library writes a line that holds the message, with site data removed. Read
[report a protocol anomaly](docs/how-to/report-a-protocol-anomaly.md).

For a vulnerability, do not open an issue. Read [SECURITY.md](SECURITY.md).

## Code contributions

The project does not accept code contributions. Pull requests are closed without a review. Describe the problem or
the feature in an issue instead.
