package com.kakao.actionbase.core.java.state.base;

import com.kakao.actionbase.codec.Versioned;
import com.kakao.actionbase.core.java.state.Event;
import com.kakao.actionbase.core.java.state.ImmutableStateValue;
import com.kakao.actionbase.core.java.state.SpecialStateValue;
import com.kakao.actionbase.core.java.state.State;
import com.kakao.actionbase.core.java.state.StateValue;
import com.kakao.actionbase.core.java.types.StructType;
import com.kakao.actionbase.core.java.types.common.StructField;
import java.util.LinkedHashMap;
import java.util.Map;
import legacy.V4Kt;

/** Delegates the transition to the v4 schema check and Layout.next. */
public class StateCompanion {
  private StateCompanion() {}

  public static State initialOf(StructType schema) {
    return ImmutableBaseState.builder().active(false).build();
  }

  public static com.kakao.actionbase.codec.State toV4(State state) {
    Map<String, Versioned> properties = new LinkedHashMap<>();
    state.properties().forEach((name, it) -> properties.put(name, new Versioned(it.version(), SpecialStateValue.isSpecialStateValue(it.value()) ? null : it.value())));
    return new com.kakao.actionbase.codec.State(state.active(), state.version(), state.createdAt(), state.deletedAt(), properties);
  }

  public static State transit(State state, Event event, StructType schema) {
    Map<String, Boolean> nullable = new LinkedHashMap<>();
    for (StructField field : schema.fields()) nullable.put(field.name(), field.nullable());
    com.kakao.actionbase.codec.State next =
        V4Kt.transit(toV4(state), event.type().name(), event.version(), event.properties(), nullable);
    Map<String, StateValue> properties = new LinkedHashMap<>();
    next.getProperties().forEach((name, it) -> {
      StateValue before = state.properties().get(name);
      Object value = V4Kt.mark(before == null ? null : before.value(), next, name, event.type().name(), event.version(), event.properties());
      properties.put(name, ImmutableStateValue.builder().version(it.getVersion()).value(value).build());
    });
    return ImmutableBaseState.builder()
        .active(next.getActive())
        .version(next.getVersion())
        .createdAt(next.getCreatedAt())
        .deletedAt(next.getDeletedAt())
        .properties(properties)
        .build();
  }
}
