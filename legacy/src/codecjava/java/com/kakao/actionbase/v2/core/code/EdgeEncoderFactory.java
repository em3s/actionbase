package com.kakao.actionbase.v2.core.code;

import com.kakao.actionbase.v2.core.edge.Edge;
import com.kakao.actionbase.v2.core.metadata.Direction;
import legacy.V2;

public class EdgeEncoderFactory {
  final EdgeEncoder<byte[]> bytesKeyValueEdgeEncoder = V2::counterKey;

  public EdgeEncoderFactory() {}

  public EdgeEncoderFactory(int poolSize) {}

  public EdgeEncoder<byte[]> getBytesKeyValueEncoder() {
    return bytesKeyValueEdgeEncoder;
  }
}
