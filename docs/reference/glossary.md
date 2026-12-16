# Glossary

Reference.

| Term | Meaning |
|---|---|
| Adapter | the target of cyclic I/O |
| Assembly | a block of bytes that groups data for I/O; CIP class 4 |
| Attribute | one value of an object |
| CIP | Common Industrial Protocol: the objects and services |
| Class, instance | the kind of an object, and one object of that kind |
| Connection point | the number of one assembly in a connection |
| Connection Manager | CIP class 6: opens and closes connections |
| Connected message | a message that uses a class 3 connection |
| CPF | Common Packet Format: the items inside an encapsulated message |
| EDS | Electronic Data Sheet: a file of the maker that describes a device |
| Electronic key | vendor id, device type, product code and revision that you expect |
| Encapsulation | the 24-byte envelope of EtherNet/IP |
| EPATH | the path of a CIP request: a list of segments |
| Exclusive owner | the one connection that writes the outputs |
| Explicit message | a request and its reply |
| Forward_Open | the service that opens a connection |
| Heartbeat | datagrams with no data, that show that the sender is alive |
| Implicit message, class 1 | cyclic data over UDP on an open connection |
| Data file | a numbered table of values in an SLC 500, MicroLogix or PLC-5 controller, such as `N7` |
| Originator | the side that opens connections and sends requests |
| O→T, T→O | originator to target, target to originator |
| PCCC | the command set of SLC 500, MicroLogix and PLC-5 controllers |
| Route | port segments that lead to a device behind another one |
| RPI, API | requested and actual packet interval |
| Scanner | the originator of cyclic I/O |
| Session | the handle that a target gives after RegisterSession |
| Tag | a named variable of a Logix controller |
| Target | the side that answers |
| Template | the definition of a structure |
| Unconnected message | a request that needs no connection |
