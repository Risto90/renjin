/*
 * Renjin : JVM-based interpreter for the R language for the statistical analysis
 * Copyright © 2010-2019 BeDataDriven Groep B.V. and contributors
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, a copy is available at
 * https://www.gnu.org/licenses/gpl-2.0.txt
 */
package org.renjin.base;

import org.renjin.RenjinVersion;
import org.renjin.eval.Context;
import org.renjin.eval.Session;
import org.renjin.packaging.LazyLoadFrame;
import org.renjin.primitives.Primitives;
import org.renjin.repackaged.guava.collect.Sets;
import org.renjin.sexp.*;

import java.io.IOException;
import java.io.InputStream;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 *  The {@code Frame} that provides the primitive functions for the
 *  the base environment as well as the base package functions written
 *  in the R language.
 *
 *  <p>
 *  The base frame is actually SHARED between the base namespace and the base environment:
 *  they are identical except for their place within the environment hierarchy.
 *  
 */
public class BaseFrame implements Frame {

  private final IdentityHashMap<Symbol, SEXP> loaded = new IdentityHashMap<Symbol, SEXP>(1100);
  
  @Override
  public Set<Symbol> getSymbols() {
    return Sets.union(Primitives.getBuiltinSymbols(), loaded.keySet());
  }

  @Override
  public SEXP getVariable(Symbol name) {
    SEXP value = Primitives.getBuiltin(name);
    if(value != null) {
      return value;
    }
    value = loaded.get(name);
    if(value != null ) {
      return value;
    }
    return Symbol.UNBOUND_VALUE;
  }
  
  @Override
  public Function getFunction(Context context, Symbol name) {
    SEXP value = Primitives.getBuiltin(name);
    if(value == null) {
      value = loaded.get(name);
    }
    if(value == null) {
      return null;
    }

    value = value.force(context);

    if(value instanceof Function) {
      return (Function)value;
    } else {
      return null;
    }
  }

  @Override
  public void setVariable(Symbol name, SEXP value) {
    loaded.put(name, value);
  }

  public BaseFrame(Session session) {
    installPlatform(session);
    installMachine();

    // This symbol is general registered by InitGraphics in main/devices.c, but since
    // we have moved that to the graphics package, we do just a quick init here.
    loaded.put(Symbol.get(".Devices"), new PairList.Builder()
      .add(StringVector.valueOf("null device"))
      .build());

    loaded.put(Symbol.get("R.version.string"),
        StringVector.valueOf("Renjin version " + RenjinVersion.getVersionName()));
  }

  private void installPlatform(Session session) {
    loaded.put(Symbol.get(".Library"), StringVector.valueOf(session.getHomeDirectory()));
    loaded.put(Symbol.get(".Library.site"), StringVector.EMPTY);
    
    loaded.put(Symbol.get(".Platform"), ListVector.newNamedBuilder()
        .add("OS.type", resolveOsName())
        .add("file.sep", "/")
        .add("GUI", "unknown")
        .add("endian", "big")
        .add("pkgType", "source")
        .add("r_arch", "")
        .add("dynlib.ext", dynlibExt())
        .build());
  }

  protected String dynlibExt() {
    String os = java.lang.System.getProperty("os.name").toLowerCase();
    if(os.contains("win")) {
      return ".dll";
    } else if(os.contains("mac")) {
      return ".dylib";
    } else {
      return ".so";
    }
  }
  
  

  @Override
  public void remove(Symbol name) {
    loaded.remove(name);
  }

  /**
   * Adds the .Machine list to the base frame,
   * a variable holding information on the numerical characteristics of the machine R is
   * running on, such as the largest double or integer and the machine's precision.
   */
  private void installMachine() {
    // TODO: I'm not sure how these values are used, but
    // I have mostly just copied them from my local R installation
    loaded.put(Symbol.get(".Machine"), ListVector.newNamedBuilder()
        .add("double.eps", DoubleVector.EPSILON)
        .add("double.neg.eps", 1.110223e-16)
        .add("double.xmin", 2.225074e-308)
        .add("double.xmax", 1.797693e+308)
        .add("double.base", 2)
        .add("double.digits", 53)
        .add("double.rounding", 5)
        .add("double.guard", 0)
        .add("double.ulp.digits", -52)
        .add("double.neg.ulp.digits", -53)
        .add("double.exponent", 11)
        .add("double.min.exp", Double.MIN_EXPONENT)
        .add("double.max.exp", Double.MAX_EXPONENT)
        .add("integer.max", Integer.MAX_VALUE)
        .add("sizeof.long", 4)
        .add("sizeof.longlong", 8)
        .add("sizeof.longdouble", 12)
        .add("sizeof.pointer", 4)
        .build());

  }

  private String resolveOsName() {
    String os = System.getProperty("os.name");
    if(os != null) {
      os = os.toLowerCase();
      if(os.contains("win")) {
        return "windows";
      }
    }
    return "unix";
  }

  @Override
  public void clear() {
    throw new UnsupportedOperationException("The base frame cannot be cleared");
  }

  @Override
  public boolean isMissingArgument(Symbol name) {
    return false;
  }
  
  /**
   * Fallback source for base package resources.
   *
   * Renjin keeps the base package as ~1700 resources inside the jar, and some
   * of them are named with a leading dot -- .onLoad.RData among them. On
   * Android those never reach the application: the packager silently drops
   * files whose name starts with a dot, so the class loader finds 1492 of the
   * resources and none of the hidden ones. Renjin then fails while building a
   * session, which looks like a broken interpreter rather than a missing file.
   *
   * Rather than guess where the host keeps them, we let the host say. An
   * application that packs those resources elsewhere -- an asset archive, a
   * file in its own storage -- installs a provider here and Renjin asks it
   * whenever the class loader comes up empty.
   *
   * Null by default: on every platform where the class loader works, nothing
   * changes at all.
   */
  /* Полное имя нарочно: Function в этом файле — это функция R
     (org.renjin.sexp.Function), и импорт одноимённого типа из guava перекрыл
     бы её вместе с половиной класса. */
  private static volatile org.renjin.repackaged.guava.base.Function<String, InputStream>
      fallbackResourceProvider = null;

  public static void setFallbackResourceProvider(
      org.renjin.repackaged.guava.base.Function<String, InputStream> provider) {
    fallbackResourceProvider = provider;
  }

  private static InputStream openFallback(String resourcePath) {
    org.renjin.repackaged.guava.base.Function<String, InputStream> provider =
        fallbackResourceProvider;
    if(provider == null) {
      return null;
    }
    return provider.apply(resourcePath);
  }

  public void load(Context context) throws IOException {
    Iterable<NamedValue> frame = LazyLoadFrame.load(context, new org.renjin.repackaged.guava.base.Function<String, InputStream>() {

      @Override
      public InputStream apply(String name) {
        String resourcePath = "/org/renjin/base/" + name;
        InputStream in = getClass().getResourceAsStream(resourcePath);
        if(in == null) {
          in = openFallback(resourcePath);
        }
        if(in == null) {
          throw new RuntimeException("Could not open resource " + resourcePath);
        }
        return in;
      }
    });
    for(NamedValue name : frame) {
      loaded.put(Symbol.get(name.getName()), name.getValue());
    }
   
    // aliases
    addPrimitiveAlias("as.double", "as.numeric");
    addPrimitiveAlias("as.double", "as.real");
    addPrimitiveAlias("is.symbol", "is.name");
    
  }

  private void addPrimitiveAlias(String primitiveName, String alias) {
    loaded.put(Symbol.get(alias), Primitives.getBuiltin(primitiveName));
  }
  
}
