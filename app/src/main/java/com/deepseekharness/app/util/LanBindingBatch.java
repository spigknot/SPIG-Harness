package com.deepseekharness.app.util;

import java.io.Closeable;
import java.io.IOException;
import java.net.BindException;
import java.util.ArrayList;
import java.util.List;

/** 每批使用调用方显式提供的获取器，不持有任何全局状态。 */
final class LanBindingBatch {
  private LanBindingBatch() {}

  interface Acquire<T extends Closeable> {
    T open(String ip) throws IOException;
  }

  static <T extends Closeable> List<T> acquire(List<String> addresses, Acquire<T> opener)
      throws IOException {
    var bound = new ArrayList<T>();
    BindException busy = null;
    if (addresses == null) return bound;
    try {
      for (String ip : addresses) {
        if (!LanAddressPolicy.numericIpLiteral(ip)) throw new IOException("LAN_NON_LITERAL: " + ip);
        try {
          bound.add(opener.open(ip));
        } catch (BindException occupied) {
          busy = occupied;
        }
      }
      if (bound.isEmpty() && busy != null) throw busy;
      return bound;
    } catch (IOException | RuntimeException | Error failure) {
      // 只有成功返回才能移交所有权；单项释放失败不妨碍其余项回收。
      for (T lease : bound) {
        try {
          lease.close();
        } catch (IOException | RuntimeException closing) {
          if (closing != failure) failure.addSuppressed(closing);
        }
      }
      throw failure;
    }
  }
}
