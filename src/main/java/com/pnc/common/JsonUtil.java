package com.pnc.common;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/** 외부 API 응답(JSON 구조가 조금씩 다른 공공데이터 등)을 방어적으로 읽기 위한 도우미 */
public final class JsonUtil {

    private JsonUtil() {
    }

    /** 여러 후보 키 중 처음으로 값이 있는 텍스트 (대소문자 무시) */
    public static String text(JsonNode node, String... keys) {
        if (node == null || node.isNull() || node.isMissingNode()) return null;
        for (String k : keys) {
            JsonNode v = node.get(k);
            if (v == null) v = findIgnoreCase(node, k);
            if (v != null && !v.isNull()) {
                String s = v.asText();
                if (s != null && !s.isBlank()) return s.trim();
            }
        }
        return null;
    }

    public static int intVal(JsonNode node, int defaultValue, String... keys) {
        String s = text(node, keys);
        if (s == null) return defaultValue;
        try {
            return (int) Math.round(Double.parseDouble(s.replaceAll("[^0-9.\\-]", "")));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public static Double doubleVal(JsonNode node, String... keys) {
        String s = text(node, keys);
        if (s == null) return null;
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** node 자신이 배열이면 그대로, {item:[...]} / {item:{...}} 형태도 리스트로 변환 */
    public static List<JsonNode> asList(JsonNode node) {
        List<JsonNode> list = new ArrayList<>();
        if (node == null || node.isNull() || node.isMissingNode()) return list;
        if (node.isArray()) {
            node.forEach(list::add);
            return list;
        }
        if (node.isObject()) {
            JsonNode item = node.get("item");
            if (item != null) return asList(item);
            list.add(node);
        }
        return list;
    }

    /** 트리 안에서 key 이름의 필드를 찾아 리스트로 반환 (깊이 우선, 대소문자 무시) */
    public static List<JsonNode> findArray(JsonNode root, String key) {
        JsonNode found = deepFind(root, key, 0);
        return asList(found);
    }

    private static JsonNode deepFind(JsonNode node, String key, int depth) {
        if (node == null || depth > 6) return null;
        if (node.isObject()) {
            JsonNode direct = findIgnoreCase(node, key);
            if (direct != null) return direct;
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                JsonNode r = deepFind(it.next().getValue(), key, depth + 1);
                if (r != null) return r;
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                JsonNode r = deepFind(child, key, depth + 1);
                if (r != null) return r;
            }
        }
        return null;
    }

    private static JsonNode findIgnoreCase(JsonNode node, String key) {
        if (!node.isObject()) return null;
        Iterator<Map.Entry<String, JsonNode>> it = node.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            if (e.getKey().equalsIgnoreCase(key)) return e.getValue();
        }
        return null;
    }
}
