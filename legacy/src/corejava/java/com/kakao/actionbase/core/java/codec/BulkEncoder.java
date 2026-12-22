package com.kakao.actionbase.core.java.codec;

import com.kakao.actionbase.codec.Directions;
import com.kakao.actionbase.codec.Index;
import com.kakao.actionbase.codec.IndexField;
import com.kakao.actionbase.codec.Key;
import com.kakao.actionbase.codec.Layout;
import com.kakao.actionbase.codec.Order;
import com.kakao.actionbase.codec.Schema;
import com.kakao.actionbase.codec.State;
import com.kakao.actionbase.codec.Write;
import com.kakao.actionbase.core.java.edge.EdgeState;
import com.kakao.actionbase.core.java.metadata.v3.EdgeTableDescriptor;
import com.kakao.actionbase.core.java.state.base.StateCompanion;
import java.util.List;
import java.util.stream.Collectors;
import legacy.V4Kt;

/** Rows come from the v4 Layout. The codec argument, the original v3 one, is only used by the tests to read them back. */
public class BulkEncoder {
  public static List<Encoded> encodeAll(StateCodec codec, EdgeState state, EdgeTableDescriptor label) {
    List<Index> indexes =
        label.schema().indexes().stream()
            .map(it -> new Index(it.index(), it.fields().stream().map(f -> new IndexField(f.field(), Order.valueOf(f.order().name()))).collect(Collectors.toList()), ""))
            .collect(Collectors.toList());
    Schema schema =
        new Schema.Edge(V4Kt.getText(), V4Kt.getText(), V4Kt.properties(label.schema().propertyNames(), name -> true), Directions.valueOf(label.schema().direction().name()), indexes);
    return new Layout(label.database() + "." + label.table(), schema)
        .change(new Key(state.source(), state.target()), new State(), StateCompanion.toV4(state)).stream()
            .map(BulkEncoder::encoded)
            .collect(Collectors.toList());
  }

  private static Encoded encoded(Write write) {
    return write instanceof Write.Put
        ? ImmutableKeyValue.of(write.getKey(), ((Write.Put) write).getValue())
        : ImmutableKey.of(write.getKey());
  }
}
