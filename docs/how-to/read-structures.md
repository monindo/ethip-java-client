# Read structures

How-to guide. List the tags of a controller, then read and write structures by member name.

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

## Read a structure by member name

```java
LogixClient logix = client.logix(target);
LogixStructure pump = logix.readStructure(new TagName("Pump")).toCompletableFuture().join();
long rpm = pump.integer("Speed");
boolean running = pump.bool("Running");
System.out.println(pump.typeName() + " " + pump.toMap());
```

A path can go deeper: `pump.integer("Motor.Speed")` or `pump.text("Stages[1].Name")`. `toMap()` gives all members.
`readStructures` reads several elements of an array of structures.

The first read of a tag also reads the tag list and the templates. The client keeps them.
[LogixStructure](../reference/api-overview.md) gives the Java type of each member.

## Use a record

Declare a record with the member names that you need:

```java
record Motor(boolean running, int speed) {
}
Motor motor = pump.as(Motor.class);
LogixStructure slower = pump.with(new Motor(true, 900));
```

`with` changes a copy only. Write it as the next section shows.

## Write a structure

```java
logix.writeStructure(new TagName("Pump"), pump.with("Speed", 900)).toCompletableFuture().join();
```

This changes the controller. `with` gives a changed copy, and `writeStructure` writes every member of it. Read the
structure just before. Between the read and the write, the controller program can change it.

To change one member only, write that member: `logix.writeTag(new TagName("Pump.Speed"), …)`.

## Read the template

To see how a controller lays a structure out, read its template.

```java
TagInfo pump = tags.stream().filter(t -> t.name().equals("Pump")).findFirst().orElseThrow();
Template template = logix.readTemplate(pump.templateId().orElseThrow()).toCompletableFuture().join();
for (TemplateMember member : template.members()) {
    System.out.println(member.name() + " at offset " + member.offset());
}
```

## Limits

- Module tags, such as `Local:1:I`, are not available by member name.
- A tag of a program needs the program tag list, a service that Rockwell does not document.
- A BOOL array is a list of 32-bit words. `bools` gives its bits.
- Member names are not yet checked against a physical controller.

## Change single bits

`readModifyWrite` sets and clears bits without a read. The masks are as large as the type.

```java
logix.readModifyWrite(new TagName("Flags"), CipType.DINT, 0x01, 0xFFFF_FFFFL)
        .toCompletableFuture().join();
```

Here it sets bit 0 and keeps the others. The second mask keeps a bit where it holds 1.
