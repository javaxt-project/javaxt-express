package javaxt.express.minification;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

//******************************************************************************
//**  JSCompressor
//******************************************************************************
/**
 *   Used to monitor a directory of javascript files and generate a single
 *   minified version of the files. The output is updated whenever a file is
 *   added, edited, moved, or deleted.
 *
 ******************************************************************************/

public class JSCompressor {

    private javaxt.io.Directory source;
    private javaxt.io.File destination;
    private int len;
    private long lastEvent;
    private final Object lock = new Object();


  //**************************************************************************
  //** main
  //**************************************************************************
  /** Command line interface. Accepts a path to the source directory and a path
   *  to the output file.
   */
    public static void main(String[] args) throws Exception {
        if (args.length<2){
            System.out.println("Usage: JSCompressor <source directory> <output file>");
            System.exit(1);
        }
        try{
            new JSCompressor(
                new javaxt.io.Directory(args[0]),
                new javaxt.io.File(args[1])
            ).watch();
        }
        catch(IllegalArgumentException | IllegalStateException e){
            System.out.println("ERROR: " + e.getMessage());
            System.exit(1);
        }
    }


  //**************************************************************************
  //** Constructor
  //**************************************************************************
    public JSCompressor(javaxt.io.Directory source, javaxt.io.File destination){
        if (!source.exists()) throw new IllegalArgumentException("Invalid directory: " + source);
        if (new javaxt.io.Directory(destination.toString()).exists()){
            throw new IllegalArgumentException("Invalid output file: " + destination);
        }

      //Use absolute paths so that we can compare paths
        try{
            this.source = new javaxt.io.Directory(source.toFile().getCanonicalPath());
            this.destination = new javaxt.io.File(destination.toFile().getCanonicalPath());
        }
        catch(Exception e){
            throw new IllegalArgumentException("Invalid path", e);
        }
        this.len = this.source.toString().length();
    }


  //**************************************************************************
  //** build
  //**************************************************************************
  /** Generates the output file from the files found in the source directory,
   *  sorted by path. The output is only written, and logged, if it has
   *  changed. Returns a list of files that could not be minified (e.g. syntax
   *  errors) and the reason why. These files are included as is.
   */
    public List<String> build(){

        TreeMap<String, javaxt.io.File> files = new TreeMap<>();
        for (javaxt.io.File file : source.getFiles("*.js", true)){
            if (isDestination(file.toString())) continue;
            files.put(file.toString().substring(len).replace("\\", "/"), file);
        }


        List<String> errors = new ArrayList<>();
        StringBuilder str = new StringBuilder();
        for (String path : files.keySet()){
            String src = files.get(path).getText("UTF-8");
            if (src==null) continue; //e.g. deleted since we listed the files

          //Minify the script. Use the original if it can't be minified.
            String text;
            try{
                text = JSMinifier.minify(src, path);
            }
            catch(IllegalArgumentException e){
                errors.add(path + ": " + e.getMessage());
                text = src;
            }

            text = text.trim();
            if (text.isEmpty()) continue;
            str.append(text);
            if (!text.endsWith(";")) str.append(";");
            str.append("\n");
        }


        String text = str.toString();
        if (!destination.exists() || !text.equals(destination.getText("UTF-8"))){
            destination.write(text, "UTF-8");
            log(destination.getName());
            for (String error : errors) System.out.println("  " + error);
        }
        return errors;
    }


  //**************************************************************************
  //** watch
  //**************************************************************************
  /** Generates the output file and updates it whenever the source directory
   *  changes. This method doesn't return. Errors in the first build are
   *  thrown. Errors after that are logged so that we keep watching.
   */
    public void watch() throws Exception {
        build();

        Thread thread = new Thread(new Runnable(){
            public void run(){
                waitForChanges();
            }
        });
        thread.setDaemon(true);
        thread.start();


      //Record that something has changed. There's no need to keep track of
      //individual events because we scan the directory for every update.
        List events = source.getEvents();
        while (true){
            javaxt.io.Directory.Event event;
            synchronized (events) {
                while (events.isEmpty()) events.wait();
                event = (javaxt.io.Directory.Event) events.remove(0);
            }

            String path = event.getFile();
            if (isDestination(path)) continue;
            log(path.length()>len ? path.substring(len).replace("\\", "/") : path);
            synchronized(lock){
                lastEvent = System.currentTimeMillis();
                lock.notifyAll();
            }
        }
    }


  //**************************************************************************
  //** waitForChanges
  //**************************************************************************
  /** Updates the output after the directory "settles down" so that a burst of
   *  events (e.g. git pull) results in a single update. Events that occur
   *  during an update trigger another update.
   */
    private void waitForChanges(){
        while (true){
            try{
                synchronized(lock){
                    while (lastEvent==0) lock.wait();
                    while (true){
                        long t = 800-(System.currentTimeMillis()-lastEvent);
                        if (t<=0) break;
                        lock.wait(t);
                    }
                    lastEvent = 0;
                }
                update();
            }
            catch(InterruptedException e){
                return;
            }
        }
    }


  //**************************************************************************
  //** isDestination
  //**************************************************************************
  /** Returns true if the given path is the output file, which may be in the
   *  source directory
   */
    private boolean isDestination(String path){
        return path.equalsIgnoreCase(destination.toString());
    }


  //**************************************************************************
  //** update
  //**************************************************************************
    private void update(){
        try{
            build();
        }
        catch(Throwable e){ //keep watching
            log("ERROR: " + e);
        }
    }


    private void log(String msg){
        System.out.println(new javaxt.utils.Date().toString("yyyy-MM-dd HH:mm:ss") + "\t" + msg);
    }
}
