package fix;

import com.android.build.api.instrumentation.AsmClassVisitorFactory;
import com.android.build.api.instrumentation.ClassContext;
import com.android.build.api.instrumentation.ClassData;
import com.android.build.api.instrumentation.InstrumentationParameters;
import java.util.Set;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Kotlin's search of words holds a copy of the whole text for every match on Android: it is led to the app's own (Matches). */
public abstract class LightMatches implements AsmClassVisitorFactory<InstrumentationParameters.None> {
  private static final String M = "java/util/regex/Matcher", OURS = "app/kagem/core/Matches";
  @Override public boolean isInstrumentable(ClassData d) { return d.getClassName().equals("kotlin.text.Regex") || d.getClassName().equals("kotlin.text.RegexKt"); }

  @Override public ClassVisitor createClassVisitor(ClassContext c, ClassVisitor next) {
    boolean inside = c.getCurrentClassData().getClassName().endsWith("Kt");
    return new ClassVisitor(Opcodes.ASM9, next) {
      private int led = 0;
      @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
        MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
        if (m == null) return null;
        if (inside) {
          boolean find = name.equals("findNext");
          if (!find && !name.equals("matchEntire")) return m;
          led++;
          m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0);
          if (find) m.visitVarInsn(Opcodes.ILOAD, 1);
          m.visitVarInsn(Opcodes.ALOAD, find ? 2 : 1);
          m.visitMethodInsn(Opcodes.INVOKESTATIC, OURS, find ? "findNext" : "entire", desc, false);
          m.visitInsn(Opcodes.ARETURN); m.visitMaxs(3, 3); m.visitEnd();
          return null;
        }
        if (!Set.of("matches", "containsMatchIn", "replace", "replaceFirst").contains(name)) return m;
        return new MethodVisitor(Opcodes.ASM9, m) {
          @Override public void visitMethodInsn(int op, String owner, String n, String d, boolean itf) {
            if (M.equals(owner) && Set.of("matches", "find", "replaceAll", "replaceFirst").contains(n)) { led++; super.visitMethodInsn(Opcodes.INVOKESTATIC, OURS, n, "(L" + M + ";" + d.substring(1), false); }
            else super.visitMethodInsn(op, owner, n, d, itf);
          }
        };
      }
      @Override public void visitEnd() { if (led != (inside ? 2 : 4)) throw new IllegalStateException("Kotlin's search of words has changed: " + led); super.visitEnd(); }
    };
  }
}
