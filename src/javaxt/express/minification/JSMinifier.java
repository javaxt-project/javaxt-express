package javaxt.express.minification;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

import java.lang.reflect.InvocationTargetException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


//******************************************************************************
//**  JSMinifier
//******************************************************************************
/**
 *   Used to minify a JavaScript file (or string)
 *
 ******************************************************************************/

public class JSMinifier {


    private static Boolean isAvailable;
    private static String unavailable;
    private static boolean warned = false;


  //**************************************************************************
  //** minify
  //**************************************************************************
  /** Used to minify a JavaScript file. The minification results may vary
   *  depending on a number of factors (e.g. missing library). Throws an
   *  IllegalArgumentException if the script can't be minified.
   */
    public static String minify(javaxt.io.File jsFile){
        return minify(jsFile.getText(), jsFile.getName());
    }


  //**************************************************************************
  //** minify
  //**************************************************************************
  /** Used to minify a JavaScript string. The minification results may vary
   *  depending on a number of factors (e.g. missing library). Throws an
   *  IllegalArgumentException if the script can't be minified.
   *  @param src JavaScript source code
   *  @param fileName Name of the file associated with the JavaScript source
   *  code (optional). Used in error messages and check if the file has
   *  already been minified (see isMinified).
   */
    public static String minify(String src, String fileName){
        if (src==null) src = "";
        if (fileName==null) fileName = "script.js";
        if (isMinified(src, fileName)) return src;


      //Use JSMin if the Closure Compiler is not available
        if (!isCompilerAvailable()){
            warn();
            try{
                return new JSMin(src).toString();
            }
            catch(Exception e){
                throw new IllegalArgumentException(fileName + ": " + getMessage(e) + " (JSMin)", e);
            }
        }


      //Minify using the Closure Compiler
        try{
            return ClosureCompiler.compile(src, fileName);
        }
        catch(Exception e){
            throw new IllegalArgumentException(getMessage(e), e);
        }
        catch(StackOverflowError e){ //e.g. very long expressions
            throw new IllegalArgumentException(fileName + ": " + getMessage(e), e);
        }
    }


  //**************************************************************************
  //** isMinified
  //**************************************************************************
  /** Returns true if a script is already minified (e.g. its name ends with
   *  ".min.js", or it's a large script with very long lines).
   */
    public static boolean isMinified(String src, String fileName){
        if (fileName!=null && fileName.toLowerCase().endsWith(".min.js")) return true;
        if (src==null || src.length()<20000) return false;
        int lines = 1;
        for (int i=0; i<src.length(); i++){
            if (src.charAt(i)=='\n') lines++;
        }
        return (src.length()/lines) > 500;
    }


  //**************************************************************************
  //** isModule
  //**************************************************************************
  /** Returns true if a script is an ES module (i.e. has import or export
   *  statements). ES modules can't be combined with other scripts. If the
   *  Closure Compiler is not available, looks for lines that start with an
   *  import or export statement.
   */
    public static boolean isModule(String src){
        if (src==null) return false;
        if (!Pattern.compile("(?:^|[;}\\n\\r])\\s*(?:import|export)\\b\\s*[\\w{*\"'$]").matcher(src).find()) return false;
        if (!isCompilerAvailable()) return Pattern.compile("(?m)^\\s*(?:import|export)\\b\\s*[\\w{*\"'$]").matcher(src).find();

      //We might have found text in a string or a comment. Import and export
      //statements are not allowed in a function, all other code is.
        if (canParse("function f(){\n" + src + "\n}")) return false;
        return canParse(src);
    }


  //**************************************************************************
  //** canParse
  //**************************************************************************
    private static boolean canParse(String src){
        try{
            ClosureCompiler.compile(src, "script.js");
            return true;
        }
        catch(Exception e){
            return !getMessage(e).contains("JSC_PARSE_ERROR"); //e.g. missing import
        }
        catch(StackOverflowError e){
            return false;
        }
    }


  //**************************************************************************
  //** isCompilerAvailable
  //**************************************************************************
  /** Returns true if the Closure Compiler can be used. Compiles a script to
   *  find out. The version of Java is not enough to tell because different
   *  versions of the compiler require different versions of Java. If false,
   *  the reason is saved in the "unavailable" variable.
   */
    private static synchronized boolean isCompilerAvailable(){
        if (isAvailable==null){
            try{
                ClosureCompiler.compile("var x = 1;", "test.js");
                isAvailable = true;
            }
            catch(Throwable t){
                isAvailable = false;
                unavailable = getReason(t);
            }
        }
        return isAvailable;
    }


  //**************************************************************************
  //** getReason
  //**************************************************************************
  /** Returns the reason why the Closure Compiler can't be used
   */
    private static String getReason(Throwable t){
        int java = javaxt.utils.Java.getVersion();
        String version = java>0 ? "Java " + java : "an unknown version of Java";
        for (Throwable e=t; e!=null; e=e.getCause()){
            if (e instanceof UnsupportedClassVersionError){
                return "The Closure Compiler requires " +
                getRequiredVersion((UnsupportedClassVersionError) e) + ". This is " + version + ".";
            }
            if (e instanceof NoSuchMethodError || e instanceof NoSuchMethodException ||
                e instanceof NoSuchFieldError || e instanceof NoSuchFieldException){
                return "The Closure Compiler is not compatible with " + version +
                " or with this library (" + getMessage(e) + ")";
            }
            if (e instanceof NoClassDefFoundError || e instanceof ClassNotFoundException){
                if (e.getCause()==null || e.getCause() instanceof ClassNotFoundException){
                    return "The Closure Compiler was not found. Add " +
                    "com.google.javascript:closure-compiler to the classpath.";
                }
            }
        }
        return "Failed to start the Closure Compiler: " + getMessage(t);
    }


  //**************************************************************************
  //** getRequiredVersion
  //**************************************************************************
  /** Returns the version of Java required by the compiler. The error thrown by
   *  Java includes the version of the class file that it couldn't load (e.g.
   *  "class file version 65.0" for Java 21).
   */
    private static String getRequiredVersion(UnsupportedClassVersionError e){
        Matcher m = Pattern.compile("class file version (\\d+)").matcher(getMessage(e));
        if (m.find()) return "Java " + (Integer.parseInt(m.group(1))-44) + " or newer";
        return "a newer version of Java";
    }


  //**************************************************************************
  //** getMessage
  //**************************************************************************
    private static String getMessage(Throwable t){
        String msg = t.getMessage();
        return msg==null ? t.getClass().getSimpleName() : msg;
    }


  //**************************************************************************
  //** warn
  //**************************************************************************
  /** Prints a warning the first time JSMin is used instead of the Closure
   *  Compiler
   */
    private static synchronized void warn(){
        if (warned) return;
        warned = true;
        System.out.println("WARNING: " + unavailable +
        " Using basic minification (comments and whitespace only).");
    }


  //**************************************************************************
  //** ClosureCompiler Class
  //**************************************************************************
  /** Minifies javascript using the Google Closure Compiler. The compiler is
   *  called using reflection because it might require a newer version of Java
   *  than the one used to compile this library (e.g. Java 8 can't compile code
   *  that references a class compiled for Java 21).
   */
    private static class ClosureCompiler {

        static String compile(String src, String fileName) throws Exception {
            try{
                return _compile(src, fileName);
            }
            catch(InvocationTargetException e){ //error thrown by the compiler
                Throwable t = e.getCause();
                if (t instanceof Error) throw (Error) t;
                throw (Exception) t;
            }
        }

        private static String _compile(String src, String fileName) throws Exception {
            Class<?> Compiler = getClass("Compiler");
            Class<?> CompilerOptions = getClass("CompilerOptions");
            Class<?> CompilationLevel = getClass("CompilationLevel");
            Class<?> WarningLevel = getClass("WarningLevel");
            Class<?> LanguageMode = getClass("CompilerOptions$LanguageMode");
            Class<?> SourceFile = getClass("SourceFile");
            Class<?> Result = getClass("Result");


          //Set options
            Object options = CompilerOptions.getConstructor().newInstance();
            CompilationLevel.getMethod("setOptionsForCompilationLevel", CompilerOptions)
            .invoke(getConstant(CompilationLevel, "SIMPLE_OPTIMIZATIONS"), options);
            WarningLevel.getMethod("setOptionsForWarningLevel", CompilerOptions)
            .invoke(getConstant(WarningLevel, "QUIET"), options);
            CompilerOptions.getMethod("setLanguageIn", LanguageMode)
            .invoke(options, getConstant(LanguageMode, "ECMASCRIPT_NEXT"));
            CompilerOptions.getMethod("setLanguageOut", LanguageMode)
            .invoke(options, getConstant(LanguageMode, "NO_TRANSPILE"));
            CompilerOptions.getMethod("setEmitUseStrict", boolean.class).invoke(options, false);


          //Compile
            Compiler.getMethod("setLoggingLevel", java.util.logging.Level.class)
            .invoke(null, java.util.logging.Level.OFF);
            ByteArrayOutputStream log = new ByteArrayOutputStream();
            Object compiler = Compiler.getConstructor(java.io.PrintStream.class)
            .newInstance(new java.io.PrintStream(log, true, "UTF-8"));
            java.lang.reflect.Method fromCode = SourceFile.getMethod("fromCode", String.class, String.class);
            Object result = Compiler.getMethod("compile", SourceFile, SourceFile, CompilerOptions)
            .invoke(compiler,
                fromCode.invoke(null, "externs.js", ""),
                fromCode.invoke(null, fileName, src),
                options
            );


          //Check for errors
            if (!Result.getField("success").getBoolean(result)){
                String error = log.toString("UTF-8").trim();
                int idx = error.indexOf("\n");
                if (idx>-1) error = error.substring(0, idx).trim();
                throw new Exception(error.isEmpty() ? "Failed to compile " + fileName : error);
            }

            return (String) Compiler.getMethod("toSource").invoke(compiler);
        }

        private static Class<?> getClass(String name) throws ClassNotFoundException {
            return Class.forName("com.google.javascript.jscomp." + name);
        }

        private static Object getConstant(Class<?> c, String name) throws Exception {
            return c.getField(name).get(null);
        }
    }


  //**************************************************************************
  //** JSMin Class
  //**************************************************************************
  /** Used to minify javascript by removing comments and unnecessary
   *  whitespaces from JavaScript files. Adapted from Douglas Crockford's
   *  JSMin C code:  https://github.com/douglascrockford/JSMin
   */
    private static class JSMin {

        private static final int EOF = -1;
        private int theA;
        private int theB;
        private int theLookahead = EOF;
        private int theX = EOF;
        private int theY = EOF;

        private InputStream stdin;
        private ByteArrayOutputStream stdout;

        public JSMin(String src) throws Exception {
            stdin = new ByteArrayInputStream(src.getBytes("UTF-8"));
            stdout = new ByteArrayOutputStream();
            jsmin();
            stdout.close();
        }

        public String toString() {
            try{
                return stdout.toString("UTF-8");
            }
            catch(Exception e){
                return null;
            }
        }


        private int get() throws Exception {
            int c = theLookahead;
            theLookahead = EOF;
            if (c == EOF) {
                c = getc(stdin);
            }
            if (c >= ' ' || c == '\n' || c == EOF) {
                return c;
            }
            if (c == '\r') {
                return '\n';
            }
            return ' ';
        }


        private int peek() throws Exception {
            theLookahead = get();
            return theLookahead;
        }

        private int next() throws Exception {
            int c = get();
            if  (c == '/') {
                switch (peek()) {
                case '/':
                    for (;;) {
                        c = get();
                        if (c <= '\n') {
                            break;
                        }
                    }
                    break;
                case '*':
                    get();
                    while (c != ' ') {
                        switch (get()) {
                        case '*':
                            if (peek() == '/') {
                                get();
                                c = ' ';
                            }
                            break;
                        case EOF:
                            error("Unterminated comment.");
                        }
                    }
                    break;
                }
            }
            theY = theX;
            theX = c;
            return c;
        }

        private void action(int d) throws Exception {
            switch (d) {
            case 1:
                putc(theA, stdout);
                if (
                    (theY == '\n' || theY == ' ') &&
                    (theA == '+' || theA == '-' || theA == '*' || theA == '/') &&
                    (theB == '+' || theB == '-' || theB == '*' || theB == '/')
                ) {
                    putc(theY, stdout);
                }
            case 2:
                theA = theB;
                if (theA == '\'' || theA == '"' || theA == '`') {
                    for (;;) {
                        putc(theA, stdout);
                        theA = get();
                        if (theA == theB) {
                            break;
                        }
                        if (theA == '\\') {
                            putc(theA, stdout);
                            theA = get();
                        }
                        if (theA == EOF) {
                            error("Unterminated string literal.");
                        }
                    }
                }
            case 3:
                theB = next();
                if (theB == '/' && (
                    theA == '(' || theA == ',' || theA == '=' || theA == ':' ||
                    theA == '[' || theA == '!' || theA == '&' || theA == '|' ||
                    theA == '?' || theA == '+' || theA == '-' || theA == '~' ||
                    theA == '*' || theA == '/' || theA == '{' || theA == '\n'
                )) {
                    putc(theA, stdout);
                    if (theA == '/' || theA == '*') {
                        putc(' ', stdout);
                    }
                    putc(theB, stdout);
                    for (;;) {
                        theA = get();
                        if (theA == '[') {
                            for (;;) {
                                putc(theA, stdout);
                                theA = get();
                                if (theA == ']') {
                                    break;
                                }
                                if (theA == '\\') {
                                    putc(theA, stdout);
                                    theA = get();
                                }
                                if (theA == EOF) {
                                    error("Unterminated set in Regular Expression literal.");
                                }
                            }
                        } else if (theA == '/') {
                            switch (peek()) {
                            case '/':
                            case '*':
                                error("Unterminated set in Regular Expression literal.");
                            }
                            break;
                        } else if (theA =='\\') {
                            putc(theA, stdout);
                            theA = get();
                        }
                        if (theA == EOF) {
                            error("Unterminated Regular Expression literal.");
                        }
                        putc(theA, stdout);
                    }
                    theB = next();
                }
            }
        }


        private void jsmin() throws Exception {

            if (peek() == 0xEF) {
                get();
                get();
                get();
            }

            theA = '\n';
            action(3);
            while (theA != EOF) {
                switch (theA) {
                case ' ':
                    action(isAlphanum(theB) ? 1 : 2);
                    break;
                case '\n':
                    switch (theB) {
                    case '{':
                    case '[':
                    case '(':
                    case '+':
                    case '-':
                    case '!':
                    case '~':
                        action(1);
                        break;
                    case ' ':
                        action(3);
                        break;
                    default:
                        action(isAlphanum(theB) ? 1 : 2);
                    }
                    break;
                default:
                    switch (theB) {
                    case ' ':
                        action(isAlphanum(theA) ? 1 : 3);
                        break;
                    case '\n':
                        switch (theA) {
                        case '}':
                        case ']':
                        case ')':
                        case '+':
                        case '-':
                        case '"':
                        case '\'':
                        case '`':
                            action(1);
                            break;
                        default:
                            action(isAlphanum(theA) ? 1 : 3);
                        }
                        break;
                    default:
                        action(1);
                        break;
                    }
                }
            }
        }


        private static int getc(InputStream is) throws Exception {
            return is.read();
        }

        private static void putc(int c, OutputStream out) throws Exception {
            out.write(c);
        }


        private static void error(String err) throws Exception{
            throw new Exception(err);
        }

        private static boolean isAlphanum(int c) {
            return c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c == '_' || c == '$' || c == '\\' || c > 126 ? true : false;
        }
    }

}
