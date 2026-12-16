# Compatibility

Reference. The third-party servers that ethip-java-client 0.1.0 was tested against, on 2026-12-14.

## Test conditions

- Each server runs unmodified, in a container, on an isolated network. The client runs in another container.
- The servers are software implementations. No physical device was tested.
- A library that is not a complete program runs through a small test program that uses its public API.
- A test is one complete exchange, for example a discovery, a read, or an open and a close. A test is not counted when
  the server does not offer the function.
- The test used the development code of version 0.1.0.
  The lists of program tags came after this test. They are not in these results.

Result of the run: 176 tests. 159 pass. 17 meet a known deviation of the server, which the notes describe.

## Results

| Server | Tests passed | Discovery | Attributes | Class 3 | Logix tags | Class 1 I/O | PCCC |
|---|---|---|---|---|---|---|---|
| OpENer 2.3 (1) | 16 of 17 | Yes | Yes | Yes | – | Partial | – |
| cpppo 5.2.5 (2) | 14 of 19 | Yes | Partial | Partial | Partial | – | – |
| libplctag ab_server 2.7.2 (3) | 12 of 14 | – | Partial | – | Partial | – | Yes |
| go-ethernetip (otfabric) 0.19.0 (4) | 41 of 42 | Yes | Yes | Yes | Yes | Partial | – |
| gologix 0.44.0-beta (5) | 13 of 17 | Yes | Yes | Partial | Partial | Yes | – |
| enip (cB-Sigma) 0.2.1 | 37 of 37 | Yes | Yes | Yes | Yes | Yes | – |
| EthernetIpCpp (f8636f1) | 9 of 9 | Yes | Yes | – | Yes | – | – |
| eipex (dd094e0) | 8 of 8 | Yes | Yes | – | – | Yes | – |
| enip-sim by steitec (447eafe) | 7 of 7 | Yes | Yes | – | – | Yes | – |
| cipdip (12c7397) (6) | 2 of 6 | – | Partial | – | – | – | – |

1. The server deviates. Class 1 I/O: it stops its multicast data when a listen-only connection opens. A second, separate client sees the same.
2. The server deviates. Attributes: its Get_Attribute_List reply has no attribute count. Class 3: a large connection fails, because its replies carry the other connection id. The client refuses them, and no setting changes this. Logix tags: the tag list fails, a write of the wrong type is accepted, and a missing tag gives no CIP error. A second, separate client sees the same tag results.
3. The server deviates. Attributes: it does not serve Identity attribute 1. Logix tags: the tag list fails. A second, separate client sees the same. PCCC: tested against the controller emulations of this server only, not against a physical controller. The character order of strings is not confirmed: this server returns the octets as written.
4. The server deviates. Class 1 I/O: it accepts a multicast connection and sends no data. A second, separate client sees the same.
5. The server deviates. Class 3: it does not answer Forward_Close, and on a large connection its reply has the wrong service code. Logix tags: the tag list fails, and a missing tag gives no CIP error. A second, separate client sees the same for Forward_Close and the tags.
6. This server omits the reply bit. The client refuses such a reply unless you set [`acceptRepliesWithoutReplyBit`](configuration.md).

| Value | Meaning |
|---|---|
| Tests passed | The tests that pass, out of the tests counted |
| Yes | Every tested operation works |
| Partial | Some tested operations work. The note gives the cause |
| – | The server does not offer it or refuses it, or it was not tested |

These projects are independent of this one. The versions are the tested ones.
