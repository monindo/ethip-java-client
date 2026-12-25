package com.monindo.protocol.ethip.client.logix;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Maps structures to records of the application and back. The record decides what is read: a name or a type that a
 * device sends never selects a class.
 */
final class RecordMapping {

    private static final String OPEN = "; open its package to com.monindo.protocol.ethip.client";

    private RecordMapping() {
    }

    static <R extends Record> R read(LogixStructure structure, Class<R> type) {
        RecordComponent[] components = type.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        Object[] arguments = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            arguments[i] = convert(structure.get(components[i].getName()), components[i].getGenericType(),
                    components[i].getName());
        }
        try {
            Constructor<R> constructor = type.getDeclaredConstructor(types);
            constructor.trySetAccessible();
            return constructor.newInstance(arguments);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("record without its canonical constructor", e);
        } catch (IllegalAccessException e) {
            throw new IllegalArgumentException("cannot create " + type.getName() + OPEN, e);
        } catch (InstantiationException e) {
            throw new IllegalArgumentException("cannot create " + type.getName(), e);
        } catch (InvocationTargetException e) {
            throw new IllegalArgumentException(type.getName() + " refused the values", e.getCause());
        }
    }

    private static final Map<Class<?>, Class<?>> BOXES = Map.of(boolean.class, Boolean.class, byte.class,
            Byte.class, short.class, Short.class, int.class, Integer.class, long.class, Long.class, float.class,
            Float.class, double.class, Double.class);

    private static Object convert(Object value, Type wanted, String name) {
        if (wanted instanceof ParameterizedType list && list.getRawType() == List.class
                && value instanceof List<?> elements) {
            Type element = list.getActualTypeArguments()[0];
            return elements.stream().map(e -> convert(e, element, name)).toList();
        }
        if (wanted instanceof Class<?> c) {
            Class<?> box = BOXES.getOrDefault(c, c);
            if (box.isRecord() && value instanceof LogixStructure s) {
                return read(s, box.asSubclass(Record.class));
            }
            if (box.isInstance(value)) {
                return value;
            }
            if (value instanceof Long n) {
                if (box == Integer.class && n == n.intValue()) {
                    return n.intValue();
                }
                if (box == Short.class && n == n.shortValue()) {
                    return n.shortValue();
                }
                if (box == Byte.class && n == n.byteValue()) {
                    return n.byteValue();
                }
            }
            if (value instanceof Double d && box == Float.class
                    && (!Double.isFinite(d) || Float.isFinite(d.floatValue()))) {
                return d.floatValue();
            }
        }
        throw new IllegalArgumentException("member " + name + " does not fit " + wanted.getTypeName());
    }

    static LogixStructure write(LogixStructure structure, Record values) {
        LogixStructure out = structure;
        for (RecordComponent component : values.getClass().getRecordComponents()) {
            String name = component.getName();
            out = out.with(name, plain(out.get(name), value(values, component)));
        }
        return out;
    }

    private static Object value(Record values, RecordComponent component) {
        try {
            component.getAccessor().trySetAccessible();
            return component.getAccessor().invoke(values);
        } catch (IllegalAccessException e) {
            throw new IllegalArgumentException("cannot read " + values.getClass().getName() + OPEN, e);
        } catch (InvocationTargetException e) {
            throw new IllegalArgumentException(values.getClass().getName() + " failed to give a value", e.getCause());
        }
    }

    /** A nested record becomes a changed copy of the structure that is there now. */
    private static Object plain(Object current, Object wanted) {
        if (wanted instanceof Record r && current instanceof LogixStructure s) {
            return write(s, r);
        }
        if (wanted instanceof List<?> list && current instanceof List<?> now && list.size() == now.size()) {
            List<Object> out = new ArrayList<>(list.size());
            for (int i = 0; i < list.size(); i++) {
                out.add(plain(now.get(i), list.get(i)));
            }
            return out;
        }
        return wanted;
    }
}
