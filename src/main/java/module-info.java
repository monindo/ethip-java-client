/** EtherNet/IP client (originator): explicit messaging, Logix tags, PCCC and I/O. */
module com.monindo.protocol.ethip.client {
    requires transitive com.monindo.protocol.ethip.common;

    exports com.monindo.protocol.ethip.client;
    exports com.monindo.protocol.ethip.client.logix;
    exports com.monindo.protocol.ethip.client.pccc;
}
