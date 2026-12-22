package com.kakao.actionbase.v2.core.code.hbase;

import legacy.V4Kt;

public class ValueUtils {
  public static int stringHash(String text) {
    return legacy.Names.code(text);
  }

  public static Object deserialize(PositionedByteRange buffer) {
    return V4Kt.parts(buffer.getBytes()).get(0);
  }
}
