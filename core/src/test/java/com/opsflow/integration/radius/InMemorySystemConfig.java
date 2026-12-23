package com.opsflow.integration.radius;

import com.opsflow.service.SystemConfigService;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** system_config 的内存替身 */
class InMemorySystemConfig implements SystemConfigService {

    private final Map<String, Map<String, String>> values = new HashMap<>();

    @Override
    public String get(String type, String key) {
        return values.getOrDefault(type, Collections.emptyMap()).get(key);
    }

    @Override
    public String get(String type, String key, String def) {
        String v = get(type, key);
        return v != null ? v : def;
    }

    @Override
    public boolean getBoolean(String type, String key, boolean def) {
        String v = get(type, key);
        return v != null ? Boolean.parseBoolean(v) : def;
    }

    @Override
    public Map<String, String> getByType(String type) {
        return new HashMap<>(values.getOrDefault(type, Collections.emptyMap()));
    }

    @Override
    public void save(String type, String key, String value, String description) {
        values.computeIfAbsent(type, k -> new HashMap<>()).put(key, value);
    }

    @Override
    public void saveBatch(String type, Map<String, String> batch) {
        values.computeIfAbsent(type, k -> new HashMap<>()).putAll(batch);
    }
}
