# Security policy

## Report a vulnerability

Send an e-mail to [dev@monindo.com](mailto:dev@monindo.com). Do not open a public issue for a vulnerability
that has no fix yet.

Include in your report:

1. The repository and the version.
2. What an attacker can do, and what access the attacker needs.
3. The steps, a packet capture or a test that shows the problem.
4. The name to credit, if you want one.

Do not test on equipment or an installation that you do not own. Remove site data, such as addresses and tag names,
from captures.

One report is enough for ethip-java-common, ethip-java-client and ethip-java-server: the same team maintains them.

## What happens next

The maintainers reproduce the problem and find the affected versions. They publish a new version with the fix, and
describe the vulnerability in its release notes. Please keep the details private until then.

## Supported versions

The latest release receives security fixes.

## What is a vulnerability

Examples:

- A message from the network stops the library, or uses memory, threads or time without a limit.
- A setting documented in `docs/` does not protect as described.
- The server executes a write, a reset or an output change that its policies must refuse.
- Octets from the network appear unescaped in a log, an event or an exception message.

EtherNet/IP has no authentication, no integrity protection and no encryption, and this library does not implement CIP
Security. Any host that reaches a device on port 44818 can talk to it. That a host on the network can read the
traffic, send a CIP service or forge an I/O datagram is a limit of the protocol, not a vulnerability of this library.
Put your devices in a separate network zone, with a firewall and no route from the office network or the Internet.

EtherNet/IP and CIP are trademarks of ODVA, Inc. This project is not affiliated with ODVA and claims no conformance.
