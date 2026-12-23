package com.seadanse;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Reads the answers of the API field by field. Reflection would need extra keep rules in Android
 * apps that are shrunk with R8.
 */
final class Json {
  private static final TypeAdapter<JsonElement> ADAPTER = new Gson().getAdapter(JsonElement.class);

  private Json() {}

  /** Turns the {@code data} of an answer into a result. */
  interface Converter<T> {
    /** Any RuntimeException means that the data does not have the expected shape. */
    T convert(JsonObject data);
  }

  /** Returns an empty object for anything that is not a JSON object. */
  static JsonObject parseObject(byte[] body) {
    if (body == null) return new JsonObject();
    try {
      JsonElement element = ADAPTER.fromJson(new String(body, StandardCharsets.UTF_8));
      if (element != null && element.isJsonObject()) return element.getAsJsonObject();
    } catch (IOException | JsonParseException | NumberFormatException error) {
      // Not JSON.
    }
    return new JsonObject();
  }

  static byte[] encode(JsonObject body) {
    return body.toString().getBytes(StandardCharsets.UTF_8);
  }

  /** The value of an optional string, or {@code null} for anything else. */
  static String optionalString(JsonObject object, String name) {
    JsonElement value = object.get(name);
    return isString(value) ? value.getAsString() : null;
  }

  static JsonObject optionalObject(JsonObject object, String name) {
    JsonElement value = object.get(name);
    return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
  }

  static String string(JsonObject object, String name) {
    return requireString(object.get(name));
  }

  static long number(JsonObject object, String name) {
    JsonElement value = object.get(name);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
      throw new IllegalArgumentException(name + " is not a number");
    return value.getAsBigDecimal().longValueExact();
  }

  static boolean bool(JsonObject object, String name) {
    JsonElement value = object.get(name);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
      throw new IllegalArgumentException(name + " is not a boolean");
    return value.getAsBoolean();
  }

  static List<String> strings(JsonObject object, String name) {
    List<String> values = new ArrayList<>();
    for (JsonElement item : array(object, name)) values.add(requireString(item));
    return Collections.unmodifiableList(values);
  }

  static <T> List<T> objects(JsonObject object, String name, Converter<T> converter) {
    List<T> values = new ArrayList<>();
    for (JsonElement item : array(object, name))
      values.add(converter.convert(item.getAsJsonObject()));
    return Collections.unmodifiableList(values);
  }

  private static JsonArray array(JsonObject object, String name) {
    JsonElement value = object.get(name);
    if (value == null) throw new IllegalArgumentException(name + " is missing");
    return value.getAsJsonArray();
  }

  private static String requireString(JsonElement value) {
    if (!isString(value)) throw new IllegalArgumentException("Expected a string");
    return value.getAsString();
  }

  private static boolean isString(JsonElement value) {
    return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
  }
}
