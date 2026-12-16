# Read structures

How-to guide. List the tags of a controller, read a structure and decode its members.

## List tags

```java
LogixClient logix = client.logix(target);
List<TagInfo> tags = logix.listTags().toCompletableFuture().join();
for (TagInfo tag : tags) {
    System.out.println(tag.name() + (tag.isStructure() ? " (structure)" : " " + tag.type().orElse(null)));
}
```

The list holds controller-scope tags. To include the tags of built-in structures, for example `STRING` and `TIMER`,
call `listTags(StructureTags.ALL)`. Read the members of a built-in structure one by one, for example
`Delay.ACC`.

## Read the template

```java
TagInfo pump = tags.stream().filter(t -> t.name().equals("Pump")).findFirst().orElseThrow();
Template template = logix.readTemplate(pump.templateId().orElseThrow()).toCompletableFuture().join();
for (TemplateMember member : template.members()) {
    System.out.println(member.name() + " at offset " + member.offset());
}
```

## Read and decode the value

A structure arrives as one `CipValue.Structure`: the structure handle and the bytes.

```java
CipValue.Structure value = (CipValue.Structure) logix.readTag("Pump").toCompletableFuture().join()
        .elements().get(0);
TemplateMember speed = template.members().stream().filter(m -> m.name().equals("Speed")).findFirst()
        .orElseThrow();
int rpm = (int) value.data().unsigned((int) speed.offset(), 4);
```

`unsigned` reads up to 4 bytes. The cast to `int` gives the signed value of a `DINT`.

To read one member, name it in the tag: `logix.readTag("Pump.Speed")`. This needs no template.

## Write a structure

Change the bytes, keep the handle, and write them back.

```java
byte[] bytes = value.data().bytes();
bytes[(int) speed.offset()] = 100;
logix.writeStructures(new TagName("Pump"), new CipValue.Structure(value.handle(), CipData.of(bytes)), 1)
        .toCompletableFuture().join();
```

This changes the controller. It writes the whole structure, so read it just before. Between the read and the write,
the controller program can change it.

## Change single bits

`readModifyWrite` sets and clears bits without a read. The masks are as large as the type.

```java
logix.readModifyWrite(new TagName("Flags"), CipType.DINT, 0x01, 0xFFFF_FFFFL)
        .toCompletableFuture().join();
```

Here it sets bit 0 and keeps the others. The second mask keeps a bit where it holds 1.
