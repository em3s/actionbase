package com.kakao.actionbase.v2.core.code;

import com.kakao.actionbase.v2.core.metadata.Direction;
import com.kakao.actionbase.v2.core.metadata.EncodedEdgeType;
import java.util.Map;
import legacy.V2;

public class DecodedEdge {
  private final boolean active;
  private final long ts;
  private final Object src;
  private final Object tgt;
  private final Map<String, VersionValue> propertyAsMap;
  private final Direction direction;
  private final int labelId;
  private final EncodedEdgeType type;

  public DecodedEdge(boolean active, long ts, Object src, Object tgt, Map<String, VersionValue> propertyAsMap, Direction direction, int labelId, EncodedEdgeType type) {
    this.active = active;
    this.ts = ts;
    this.src = src;
    this.tgt = tgt;
    this.propertyAsMap = propertyAsMap;
    this.direction = direction;
    this.labelId = labelId;
    this.type = type;
  }

  public static DecodedEdge from(KeyFieldValue<byte[]> row, Map<Integer, String> names) {
    return V2.decode(row.key, row.value, names);
  }

  public static DecodedEdge fromMetastore(KeyValue<String> row, Map<Integer, String> names) {
    throw new UnsupportedOperationException("v4 has no metastore");
  }

  public boolean isActive() { return active; }

  public long getTs() { return ts; }

  public Object getSrc() { return src; }

  public Object getTgt() { return tgt; }

  public Map<String, VersionValue> getPropertyAsMap() { return propertyAsMap; }

  public Direction getDirection() { return direction; }

  public int getLabelId() { return labelId; }

  public EncodedEdgeType getType() { return type; }
}
