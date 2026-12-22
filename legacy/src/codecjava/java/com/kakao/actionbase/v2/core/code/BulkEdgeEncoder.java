package com.kakao.actionbase.v2.core.code;

import com.kakao.actionbase.v2.core.edge.BulkLoadEdge;
import com.kakao.actionbase.v2.core.edge.BulkLoadVertex;
import com.kakao.actionbase.v2.core.metadata.LabelDTO;
import java.util.List;
import legacy.V2;

/** Every row comes from the v4 Layout.load. */
public class BulkEdgeEncoder {
  public static List<TypedKeyFieldValue<byte[]>> bulkEncodeAll(EdgeEncoder<byte[]> encoder, BulkLoadEdge edge, LabelDTO label) {
    return V2.load(label, edge);
  }

  public static List<TypedKeyFieldValue<byte[]>> bulkEncodeVertex(EdgeEncoder<byte[]> encoder, BulkLoadVertex vertex, LabelDTO label) {
    return V2.load(label, vertex);
  }
}
