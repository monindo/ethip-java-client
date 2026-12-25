# ethip-java-client

[![Maven](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fmaven.monindo.com%2Fcom%2Fmonindo%2Fprotocol%2Fethip-client%2Fmaven-metadata.xml&label=maven.monindo.com)](https://maven.monindo.com/com/monindo/protocol/ethip-client/maven-metadata.xml)
[![Javadoc](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fmaven.monindo.com%2Fcom%2Fmonindo%2Fprotocol%2Fethip-client%2Fmaven-metadata.xml&label=Javadoc&color=blue)](https://maven.monindo.com/com/monindo/protocol/ethip-client/0.2.0/javadoc/index.html)
[![SBOM](https://img.shields.io/badge/SBOM-CycloneDX-blue)](https://maven.monindo.com/com/monindo/protocol/ethip-client/0.2.0/ethip-client-0.2.0-cyclonedx.json)
[![Licence](https://img.shields.io/github/license/monindo/ethip-java-client)](LICENSE)
[![Java 21](https://img.shields.io/badge/Java-21%2B-orange)](https://openjdk.org/projects/jdk/21/)

A Java client for EtherNet/IP and CIP devices. It reads and writes Logix tags, exchanges cyclic I/O data and calls
any CIP service. It is part of the [Monindo protocol libraries](#monindo-protocol-libraries).

`com.monindo.protocol:ethip-client` · Java 21 or later · AGPL-3.0-only · no runtime dependency outside the JDK and
ethip-java-common

**Tested against 10 independent EtherNet/IP servers:** 168 of 185 tests pass, and the other 17 meet a known
deviation of the server. See the [compatibility matrix](docs/reference/compatibility.md).

## Good at

- Logix tags by name: read, write and list, with large arrays.
- [Structures by member name](docs/how-to/read-structures.md) and [tag subscriptions](docs/how-to/watch-tags.md).
- SLC 500, MicroLogix and PLC-5 data files over [PCCC](docs/how-to/read-pccc.md).
- Device discovery, explicit messages (unconnected and class 3) and class 1 I/O connections.
- Defensive decoding: each length is checked before use, and each reply must match its request. A hostile device
  affects only its own requests.
- Explicit writes: reads never change a device, and the client never repeats a write after a timeout.
- A small footprint: no runtime dependency outside the JDK and ethip-java-common.

## Good to know

- Version 0.x: the API can change before 1.0.
- Not yet tried on physical controllers. Test with your device before you rely on it.
- PCCC is checked against one third-party simulator only. The character order of PCCC strings is not confirmed.
- Not available yet: class 0 connections and CIP Security.
- The list of program tags follows existing practice, not an official document.
- I/O is cyclic: a change-of-state request is served cyclically. I/O connections above 511 octets are not yet tested
  against a third-party device.
- A reply without the reply bit is refused. A [setting](docs/reference/configuration.md) accepts it.
- Every service and its limits: [Supported services](docs/reference/supported-services.md).

## Add the dependency

The library is in the Maven repository of Monindo. Add the repository to the `pom.xml` of your project:

```xml
<repositories>
    <repository>
        <id>monindo</id>
        <url>https://maven.monindo.com</url>
    </repository>
</repositories>
```

Then add the dependency:

```xml
<dependency>
    <groupId>com.monindo.protocol</groupId>
    <artifactId>ethip-client</artifactId>
    <version>0.2.0</version>
</dependency>
```

With Gradle:

```kotlin
repositories {
    mavenCentral()
    maven("https://maven.monindo.com")
}

dependencies {
    implementation("com.monindo.protocol:ethip-client:0.2.0")
}
```

The client brings ethip-common with it.

## Quick start

```java
try (EthipClient client = EthipClient.builder()
        .originator(vendorId, serialNumber)
        .anomalyReports(true)
        .build()) {
    client.connect();
    LogixClient logix = client.logix(EthipTarget.logix("192.0.2.10", 0));
    TagValue value = logix.readTag("Counter").toCompletableFuture().join();
}
```

`vendorId` is your CIP vendor id. The library has no default. [First steps](docs/tutorials/first-steps.md) explains
each line. With `anomalyReports(true)`, a device that does not follow the protocol gives a log line that you can paste
into an issue: see [report a protocol anomaly](docs/how-to/report-a-protocol-anomaly.md).

## Documentation

| You want to | Read |
|---|---|
| Start from zero | [First steps](docs/tutorials/first-steps.md) |
| Read and write tags | [Tags](docs/how-to/read-and-write-tags.md) |
| Read structures (UDT) | [Structures](docs/how-to/read-structures.md) |
| Watch tags for changes | [Watch tags](docs/how-to/watch-tags.md) |
| Talk to SLC 500, MicroLogix or PLC-5 | [PCCC](docs/how-to/read-pccc.md) |
| Exchange cyclic data | [I/O](docs/how-to/run-io.md) |
| Solve a problem | [Troubleshooting](docs/how-to/troubleshoot.md) |
| Check a device or library | [Compatibility](docs/reference/compatibility.md) |
| See every public class and method | [Javadoc](https://maven.monindo.com/com/monindo/protocol/ethip-client/0.2.0/javadoc/index.html) |
| See every page | [Documentation](docs/README.md) |
| See what changed in each version | [Changelog](CHANGELOG.md) |

## Tested with

The client was tested in containers on an isolated network, against unmodified third-party projects.
No physical device was tested.

- Servers: OpENer 2.3, cpppo 5.2.5, libplctag ab_server 2.7.2, go-ethernetip (otfabric) 0.19.0, gologix
  0.44.0-beta, enip (cB-Sigma) 0.2.1, EthernetIpCpp, eipex, enip-sim (steitec) and cipdip.
- PCCC: the SLC 500, MicroLogix and PLC-5 emulations of ab_server.

The results are in the [compatibility matrix](docs/reference/compatibility.md).

## Build

To build the library from the sources, you need JDK 21 or later and Maven 3.9 or later. Clone `ethip-java-common`,
`ethip-java-client` and `ethip-java-server` into the same parent directory. Build them in that order. In each
repository, run:

```bash
mvn -B install
```

## Security

EtherNet/IP has no authentication and no encryption, and this library does not implement CIP Security. The client
changes a device only on an explicit call, and it treats every reply as untrusted. Put your devices in a protected
network zone, and do not expose ports 44818 and 2222 to an office network or to the Internet. The project does not
claim IEC 62443 compliance or certification.

To report a vulnerability, read [SECURITY.md](SECURITY.md). To report a bug or ask for a feature, read
[CONTRIBUTING.md](CONTRIBUTING.md).

## SBOM and signatures

Each release in the Maven repository has an SBOM, in the CycloneDX format. It lists the library and its dependencies,
with their versions and licences. Read the
[SBOM of the latest release](https://maven.monindo.com/com/monindo/protocol/ethip-client/0.2.0/ethip-client-0.2.0-cyclonedx.json).

Monindo signs each file of a release with its release key. The signature of a file is the file with `.asc` added to
its name, in the same folder. The release key:

- User ID: `Monindo <dev@monindo.com>`
- Fingerprint: `9B89 50E0 AE27 1249 B236  D753 7F60 8781 D422 5E28`

To verify the jar of the latest release, download the jar and its signature, get the key from a key server, then
verify the signature:

```bash
URL=https://maven.monindo.com/com/monindo/protocol/ethip-client/0.2.0
curl -fsSLO "$URL/ethip-client-0.2.0.jar"
curl -fsSLO "$URL/ethip-client-0.2.0.jar.asc"
gpg --keyserver hkps://keys.openpgp.org --recv-keys 9B8950E0AE271249B236D7537F608781D4225E28
gpg --verify ethip-client-0.2.0.jar.asc ethip-client-0.2.0.jar
```

gpg must print `Good signature from "Monindo <dev@monindo.com>"`. If it warns that the key is not certified, make
sure that the fingerprint that it prints is the fingerprint above.

## Monindo protocol libraries

Monindo publishes open-source Java libraries and command-line tools for building and industrial automation protocols.
They share one design: Java 21 or later, no third-party runtime dependency in the core libraries, network writes
refused by a server until the application allows them, and tests against independent third-party implementations.

| Protocol | Shared layer | Client | Server | Command line | Other |
|---|---|---|---|---|---|
| BACnet | [bacnet-java-common](https://github.com/monindo/bacnet-java-common) | [bacnet-java-client](https://github.com/monindo/bacnet-java-client) | [bacnet-java-server](https://github.com/monindo/bacnet-java-server) | [bacnet-cli](https://github.com/monindo/bacnet-cli) (`bacnet`) | |
| EtherNet/IP and CIP | [ethip-java-common](https://github.com/monindo/ethip-java-common) | [ethip-java-client](https://github.com/monindo/ethip-java-client) | [ethip-java-server](https://github.com/monindo/ethip-java-server) | [ethip-cli](https://github.com/monindo/ethip-cli) (`ethip`) | |
| Modbus | [modbus-java-common](https://github.com/monindo/modbus-java-common) | [modbus-java-client](https://github.com/monindo/modbus-java-client) | [modbus-java-server](https://github.com/monindo/modbus-java-server) | [modbus-cli](https://github.com/monindo/modbus-cli) (`modbus`) | [modbus-java-serial](https://github.com/monindo/modbus-java-serial) (serial ports) |
| S7comm | [s7comm-java-common](https://github.com/monindo/s7comm-java-common) | [s7comm-java-client](https://github.com/monindo/s7comm-java-client) | [s7comm-java-server](https://github.com/monindo/s7comm-java-server) | [s7comm-cli](https://github.com/monindo/s7comm-cli) (`s7`) | |

## Licence

AGPL-3.0-only. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

EtherNet/IP and CIP are trademarks of ODVA, Inc. This project is not affiliated with or endorsed by ODVA and claims
no conformance.
