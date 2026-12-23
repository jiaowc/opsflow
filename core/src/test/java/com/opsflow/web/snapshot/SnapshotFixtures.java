package com.opsflow.web.snapshot;

import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 接口 JSON 快照用的固定数据：按字段类型填确定的值（含小数秒的时间、java.util.Date、枚举、列表、Map、嵌套对象），
 * 同一个类每次填出来都一样，输出的 JSON 只取决于序列化配置。
 */
public final class SnapshotFixtures {

    /** 2026-01-02 03:04:05.120（东八区），带毫秒，检查时间格式和时区 */
    public static final LocalDateTime TIME = LocalDateTime.of(2026, 1, 2, 3, 4, 5, 120_000_000);
    public static final Date DATE = new Date(1767294245120L);

    private SnapshotFixtures() {
    }

    /** 包下所有可实例化的类（只取主代码，不含同包的测试类），按类名排序 */
    public static List<Class<?>> classesIn(String... packages) {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter((reader, factory) -> true);
        Set<String> names = new TreeSet<>();
        for (String p : packages) {
            scanner.findCandidateComponents(p).forEach(bd -> names.add(bd.getBeanClassName()));
        }
        List<Class<?>> out = new ArrayList<>();
        for (String n : names) {
            try {
                Class<?> c = Class.forName(n);
                if (!c.isEnum() && !c.isInterface() && !Modifier.isAbstract(c.getModifiers()) && !isTestClass(c)) {
                    out.add(c);
                }
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }
        return out;
    }

    /** 来自 test-classes 目录或测试 jar（如企业版测试引用的 opsflow-core-*-tests.jar）的类 */
    private static boolean isTestClass(Class<?> c) {
        var source = c.getProtectionDomain().getCodeSource();
        String location = source == null || source.getLocation() == null ? "" : source.getLocation().toString();
        return location.contains("/test-classes") || location.endsWith("-tests.jar");
    }

    /** 用无参构造创建，不能创建时返回 null */
    public static Object newInstance(Class<?> type) {
        try {
            var ctor = type.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** 创建并把所有非静态字段填上确定的值（嵌套对象最多两层） */
    public static Object filled(Class<?> type) {
        return filled(type, 0, new int[]{0});
    }

    private static Object filled(Class<?> type, int depth, int[] seq) {
        Object bean = newInstance(type);
        if (bean == null) {
            return null;
        }
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) {
                    continue;
                }
                seq[0]++;
                Object v = valueFor(f.getType(), f.getGenericType(), f.getName(), depth, seq);
                if (v == null) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    f.set(bean, v);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    // final 字段或模块限制：保持默认值
                }
            }
        }
        return bean;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object valueFor(Class<?> t, Type generic, String name, int depth, int[] seq) {
        int n = seq[0];
        if (t == String.class) return name + "-" + n;
        if (t == Long.class || t == long.class) return 1000L + n;
        if (t == Integer.class || t == int.class) return n;
        if (t == Short.class || t == short.class) return (short) n;
        if (t == Boolean.class || t == boolean.class) return n % 2 == 0;
        if (t == Double.class || t == double.class) return n + 0.5d;
        if (t == Float.class || t == float.class) return n + 0.25f;
        if (t == BigDecimal.class) return new BigDecimal("12.340");
        if (t == LocalDateTime.class) return TIME;
        if (t == LocalDate.class) return TIME.toLocalDate();
        if (t == LocalTime.class) return TIME.toLocalTime();
        if (t == Instant.class) return DATE.toInstant();
        if (t == Date.class) return DATE;
        if (t == byte[].class) return new byte[]{1, 2, 3};
        if (t.isEnum()) {
            Object[] values = t.getEnumConstants();
            return values.length == 0 ? null : values[n % values.length];
        }
        if (Collection.class.isAssignableFrom(t)) {
            Collection col = Set.class.isAssignableFrom(t) ? new LinkedHashSet<>() : new ArrayList<>();
            Class<?> elem = typeArg(generic, 0);
            Object v = elem == null ? null : valueFor(elem, elem, name, depth + 1, seq);
            if (v != null) {
                col.add(v);
            }
            return col;
        }
        if (Map.class.isAssignableFrom(t)) {
            Map<String, Object> m = new LinkedHashMap<>();
            Class<?> valueType = typeArg(generic, 1);
            if (valueType != null && valueType != Object.class) {
                // 值有具体类型（如 Map<String, String>）：只放这种类型的值和一个 null
                m.put("first", valueFor(valueType, valueType, name, depth + 1, seq));
                m.put("empty", null);
                return m;
            }
            m.put("text", name);
            m.put("number", n);
            m.put("time", TIME);
            m.put("date", DATE);
            m.put("empty", null);
            m.put("list", List.of("a", "b"));
            return m;
        }
        if (t == Object.class) return name + "-object";
        if (depth < 2 && t.getName().startsWith("com.opsflow.")) {
            return filled(t, depth + 1, seq);
        }
        return null;
    }

    private static Class<?> typeArg(Type generic, int i) {
        if (generic instanceof ParameterizedType) {
            Type a = ((ParameterizedType) generic).getActualTypeArguments()[i];
            if (a instanceof Class) return (Class<?>) a;
            if (a instanceof ParameterizedType) return (Class<?>) ((ParameterizedType) a).getRawType();
        }
        return null;
    }
}
