package fix;

import com.android.build.api.instrumentation.AsmClassVisitorFactory;
import com.android.build.api.instrumentation.ClassContext;
import com.android.build.api.instrumentation.ClassData;
import com.android.build.api.instrumentation.InstrumentationParameters;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/** The library's hidden browser is opened, watched and closed by the app's own code (HiddenWeb): three of its methods are led there. */
public abstract class HiddenPages implements AsmClassVisitorFactory<InstrumentationParameters.None> {
  private static final String W = "com/lagradost/cloudstream3/network/WebViewResolver";
  @Override public boolean isInstrumentable(ClassData d) { String n = W.replace('/', '.'); return d.getClassName().equals(n) || d.getClassName().equals(n + "$Companion"); }

  @Override public ClassVisitor createClassVisitor(ClassContext c, ClassVisitor next) {
    boolean own = c.getCurrentClassData().getClassName().endsWith("Companion");
    return new ClassVisitor(Opcodes.ASM9, next) {
      private int led = 0;
      @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
        MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
        String to = own ? (name.equals("getWebViewUserAgent1") ? "agent" : null) : name.equals("intercept") ? "intercept" : name.equals("resolveUsingWebView") && desc.startsWith("(Lokhttp3/Request;") ? "resolve" : null;
        if (m == null || to == null) return m;
        led++;
        int args = Type.getArgumentTypes(desc).length;
        m.visitCode();
        if (!own) for (int i = 0; i <= args; i++) m.visitVarInsn(Opcodes.ALOAD, i);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, "com/lagradost/cloudstream3/network/HiddenWeb", to, own ? desc : "(L" + W + ";" + desc.substring(1), false);
        m.visitInsn(Opcodes.ARETURN); m.visitMaxs(args + 1, args + 1); m.visitEnd();
        return null;
      }
      @Override public void visitEnd() { if (led != (own ? 1 : 2)) throw new IllegalStateException("the library's hidden browser has changed: " + led); super.visitEnd(); }
    };
  }
}
