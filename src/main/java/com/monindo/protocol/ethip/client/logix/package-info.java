/**
 * The tag services of Logix controllers: read, write, list tags and read structure templates.
 *
 * <p>{@link LogixClient} sends the services over one {@link com.monindo.protocol.ethip.client.MessageChannel}. Get
 * it from {@link com.monindo.protocol.ethip.client.EthipClient#logix(com.monindo.protocol.ethip.client.EthipTarget)
 * EthipClient.logix}. The values are the {@link com.monindo.protocol.ethip.TagValue} and
 * {@link com.monindo.protocol.ethip.CipValue} types of the common module.
 * {@snippet class=JavadocSnippetsTest region=tags}
 *
 * <h2>Two ways to name a tag</h2>
 * <ul>
 * <li>By name: {@link com.monindo.protocol.ethip.TagName}, for example {@code Fans[1].Speed} or
 *     {@code Program:Main.Count}. It works on every controller.</li>
 * <li>By the instance of its Symbol object: {@link SymbolInstance}. The path is shorter, so more requests fit in
 *     one message. Controllers accept it from version 21. The instance numbers change when the program
 *     changes.</li>
 * </ul>
 *
 * <h2>Lists and structures</h2>
 * {@link LogixClient#listTags()} gives the controller-scope tags as {@link TagInfo}, and
 * {@link LogixClient#listProgramTags(String)} the tags of one program as {@link ProgramTag}. A structure value
 * arrives as octets ({@link com.monindo.protocol.ethip.CipValue.Structure}): {@link LogixClient#readTemplate(int)}
 * gives its {@link Template}, with the name, type and offset of each {@link TemplateMember}.
 * {@snippet class=JavadocSnippetsTest region=browse}
 *
 * <p>Every name in a list comes from the controller: treat it as untrusted text, for example before you show it or
 * log it.
 */
package com.monindo.protocol.ethip.client.logix;
