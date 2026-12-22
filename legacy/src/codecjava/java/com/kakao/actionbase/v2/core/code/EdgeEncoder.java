package com.kakao.actionbase.v2.core.code;

import com.kakao.actionbase.v2.core.edge.Edge;
import com.kakao.actionbase.v2.core.metadata.Direction;

public interface EdgeEncoder<T> {
  T encodeCounterEdgeKey(Edge edge, Direction dir, int id);
}
