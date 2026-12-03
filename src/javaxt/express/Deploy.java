package javaxt.express;

import java.util.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;

import javaxt.utils.Value;
import javaxt.utils.Console;
import javaxt.express.minification.JSMinifier;


//******************************************************************************
//**  Deploy
//******************************************************************************
/**
 *   Command line app used to package and deploy a web application. Assumes
 *   jar files are found in the /dist folder of the input directory and
 *   web-related files are in the /web directory.
 *
 ******************************************************************************/

public class Deploy {

  /** Project directory */
    private javaxt.io.Directory project;

  /** Output directory */
    private javaxt.io.Directory target;

  /** Path to the packaged web app, relative to the output directory. Only used
   *  when deploying both the web app and the web services.
   */
    private String webDir = "web";

  /** Web directory in the project */
    private javaxt.io.Directory input;

  /** Directory used to store the packaged web app */
    private javaxt.io.Directory output;

    private boolean minify = true;
    private boolean clean = false;
    private boolean interactive = false;
    private HashSet<String> excludes = new HashSet<>();
    private LinkedHashSet<String> includes = new LinkedHashSet<>();

  /** Generated scripts, by path */
    private LinkedHashMap<String, Bundle> bundles = new LinkedHashMap<>();

  /** Generated html files and manifests, by path */
    private LinkedHashMap<String, String> documents = new LinkedHashMap<>();

  /** Paths of the scripts that were bundled */
    private HashSet<String> bundled = new HashSet<>();

  /** Paths of the scripts sourced in html pages */
    private HashSet<String> pageScripts = new HashSet<>();

  /** Used to identify ES modules, by path */
    private HashMap<String, Boolean> modules = new HashMap<>();

  /** Names of the files with a list of everything that was deployed. They are
   *  saved in the output directory and are used to identify directories that
   *  can be cleaned automatically.
   */
    private static final String LOG_FILE = ".deploy";
    private static final String JAR_LOG_FILE = ".deploy-jars";

  /** Command line options */
    private static final List<String> OPTIONS = Arrays.asList("-deploy", "-output",
    "-option", "-webDir", "-minify", "-clean", "-include", "-exclude");

    private static final String USAGE =
        "Usage: -deploy <project directory> -output <output directory>\r\n" +
        "Options:\r\n" +
        "  -option <1|2|3>      1 = Web App, 2 = Web Services, 3 = Both (skips the menu)\r\n" +
        "  -webDir <path>       Where to put the web app when deploying both, relative to\r\n" +
        "                       the output directory. Default is \"web\".\r\n" +
        "  -minify false        Bundle scripts without minifying them\r\n" +
        "  -clean               Delete files in the output directory that are not part of\r\n" +
        "                       the deployment (web services: only jar files). Otherwise,\r\n" +
        "                       users are prompted to delete them, or they are only logged\r\n" +
        "                       if there are no prompts.\r\n" +
        "  -include <paths>     Scripts that are not sourced in a page or a manifest\r\n" +
        "                       (comma delimited, relative to the web directory)\r\n" +
        "  -exclude <paths>     Files and directories to skip\r\n" +
        "                       (comma delimited, relative to the web directory)";


  //**************************************************************************
  //** Command Line Interface
  //**************************************************************************
  /** Used to instantiate the class via command line args. Users are prompted
   *  for anything that's missing, and to confirm the output directory. Example:
   <pre>
    -deploy /path/to/project -output /path/to/output -option 1
   </pre>
   */
    public static void main(String[] arr) {
        try{
            HashMap<String, String> args = getArgs(arr);
            boolean minify = getBoolean(args, "-minify", true);
            boolean clean = getBoolean(args, "-clean", false);


          //Get option
            Integer option;
            boolean interactive = false;
            if (args.containsKey("-option")){
                option = getOption(args.get("-option"));
                if (option==null) throw new IllegalArgumentException(
                "Invalid option: " + args.get("-option") + " (expected 1, 2, or 3)");
            }
            else{
                interactive = true;
                System.out.print(
                    "\r\n"+
                    "------------------------------------------\r\n"+
                    " Please select from the following options:\r\n"+
                    "------------------------------------------\r\n"+
                    "  1. Deploy Web App\r\n"+
                    "  2. Deploy Web Services\r\n"+
                    "  3. Both\r\n"
                );
                option = getOption(getInput("\r\n> "));
                while (option==null){
                    System.out.println("  ERROR: Invalid Entry!");
                    option = getOption(getInput("\r\n> "));
                }
            }
            if (option!=3 && args.containsKey("-webDir")) throw new IllegalArgumentException(
            "-webDir can only be used with option 3. Use -output to specify where to put the web app.");


          //Get directories
            if (args.get("-deploy")==null || args.get("-output")==null) interactive = true;
            javaxt.io.Directory input = getDirectory(args.get("-deploy"), "\r\nProject directory: ", true);
            javaxt.io.Directory output = getDirectory(args.get("-output"), "\r\nOutput directory: ", false);


          //Deploy
            Deploy deploy = new Deploy(input, output);
            deploy.setMinify(minify);
            deploy.setClean(clean);
            deploy.interactive = interactive;
            if (args.containsKey("-webDir")) deploy.setWebDir(args.get("-webDir"));
            for (String path : split(args.get("-include"))) deploy.include(path);
            for (String path : split(args.get("-exclude"))) deploy.exclude(path);
            if (interactive && !deploy.confirm(option)){
                System.out.println("\r\nCancelled. Nothing was deployed.");
                return;
            }
            deploy.run(option);
        }
        catch(IllegalArgumentException | IllegalStateException e){
            System.out.println("\r\nERROR: " + e.getMessage());
            System.exit(1);
        }
        catch(Exception e){
            e.printStackTrace();
            System.exit(1);
        }
    }


  //**************************************************************************
  //** confirm
  //**************************************************************************
  /** Prompts the user to confirm where files will be copied to. Default answer
   *  is yes.
   */
    private boolean confirm(int option){
        System.out.println();
        if (option!=2) confirm("Web App", getWebDirectory(option));
        if (option!=1) confirm("Web Services", target);
        return ask("\r\nDo you want to continue? [Y/n] ", true);
    }

    private static void confirm(String name, javaxt.io.Directory dir){
        System.out.println("Deploy " + name + " to " + dir + (dir.exists() ? "" : " (new directory)"));
    }


  //**************************************************************************
  //** getArgs
  //**************************************************************************
  /** Used to parse command line args. Throws an exception if there's anything
   *  that we don't recognize (e.g. typos) instead of ignoring it.
   */
    private static HashMap<String, String> getArgs(String[] arr){
        HashMap<String, String> args = Console.parseArgs(arr);
        for (String key : args.keySet()){
            String value = args.get(key);
            if (!OPTIONS.contains(key)) throw new IllegalArgumentException(
            "Unsupported option: " + key + "\r\n\r\n" + USAGE);

          //Users are prompted for the directories if they are missing
            boolean isOptional = key.equals("-deploy") || key.equals("-output") || key.equals("-clean");
            if (value==null && !isOptional){
                throw new IllegalArgumentException("Missing value for " + key + "\r\n\r\n" + USAGE);
            }

          //On Windows, a backslash before a closing quote escapes the quote
            if (value!=null && value.contains("\"")) throw new IllegalArgumentException(
            "Invalid value for " + key + ": " + value + "\r\nRemove the backslash at the end of the path.");
        }


      //Check for values without an option. Note that parseArgs ignores them.
        for (int i=0; i<arr.length; i++){
            if (arr[i].startsWith("-")){
                if (i<arr.length-1 && !arr[i+1].startsWith("-")) i++;
            }
            else{
                throw new IllegalArgumentException("Unexpected argument: " + arr[i] +
                "\r\nUse quotes around paths with spaces.");
            }
        }
        return args;
    }


  //**************************************************************************
  //** getBoolean
  //**************************************************************************
    private static boolean getBoolean(HashMap<String, String> args, String key, boolean defaultValue){
        if (!args.containsKey(key)) return defaultValue;
        String value = args.get(key);
        if (value==null || value.equalsIgnoreCase("true")) return true;
        if (value.equalsIgnoreCase("false")) return false;
        throw new IllegalArgumentException("Invalid value for " + key + ": " + value + " (expected true or false)");
    }


  //**************************************************************************
  //** getOption
  //**************************************************************************
  /** Returns the option selected by the user (1-3) or null if it's invalid
   */
    private static Integer getOption(String str){
        return str.matches("[1-3]") ? Integer.valueOf(str) : null;
    }


  //**************************************************************************
  //** getDirectory
  //**************************************************************************
  /** Returns a directory specified via the command line. Prompts the user if
   *  the path is missing.
   */
    private static javaxt.io.Directory getDirectory(String path, String prompt, boolean mustExist){
        boolean isMissing = path==null || path.trim().isEmpty();
        while (true){
            if (isMissing){
                path = getInput(prompt);
                if (path.startsWith("\"") && path.endsWith("\"") && path.length()>1){ //e.g. "Copy as path"
                    path = path.substring(1, path.length()-1).trim();
                }
                if (path.isEmpty()) continue;
            }

            javaxt.io.Directory dir = new javaxt.io.Directory(path);
            if (!mustExist || dir.exists()) return dir;
            if (!isMissing) throw new IllegalArgumentException("Directory not found: " + path);
            System.out.println("  ERROR: Directory not found!");
        }
    }


  //**************************************************************************
  //** getInput
  //**************************************************************************
  /** Used to prompt the user for an input
   */
    private static String getInput(String prompt){
        String str = Console.getInput(prompt);
        if (str==null) throw new IllegalArgumentException("Missing input\r\n\r\n" + USAGE); //no console
        return str.replace("\uFEFF", "").trim(); //PowerShell may add a byte order mark
    }


  //**************************************************************************
  //** ask
  //**************************************************************************
  /** Used to ask the user a yes/no question
   */
    private static boolean ask(String prompt, boolean defaultAnswer){
        while (true){
            String input = getInput(prompt);
            if (input.isEmpty()) return defaultAnswer;
            Boolean answer = new Value(input).toBoolean();
            if (answer!=null) return answer;
        }
    }


  //**************************************************************************
  //** Constructor
  //**************************************************************************
  /** Used to instantiate the class. Call run() to deploy.
   *  @param project Project directory. The web app is found in the "web"
   *  directory and the jar files are found in the "dist" directory.
   *  @param target Output directory. Created as needed. If both the web app and
   *  the web services are deployed, the web app is stored in a subdirectory (see
   *  setWebDir).
   */
    public Deploy(javaxt.io.Directory project, javaxt.io.Directory target){
        if (!project.exists()) throw new IllegalArgumentException("Directory not found: " + project);
        this.project = getDirectory(project);
        this.target = getDirectory(target);
    }


  //**************************************************************************
  //** setWebDir
  //**************************************************************************
  /** Used to set the directory used to store the web app when deploying both
   *  the web app and the web services. Default is "web".
   *  @param path Path relative to the output directory (e.g. "web/app")
   */
    public void setWebDir(String path){
        String str = path==null ? "" : path.trim().replace("\\", "/");
        boolean isValid = !str.isEmpty() && !str.startsWith("/") && !str.contains(":");
        for (String s : str.split("/")){
            if (s.equals("..") || s.equals(".")) isValid = false;
        }
        if (!isValid) throw new IllegalArgumentException(
        "Invalid web directory: " + path + " (expected a path relative to the output directory)");
        webDir = normalize(str);
    }


  //**************************************************************************
  //** getWebDirectory
  //**************************************************************************
  /** Returns the directory used to store the packaged web app
   */
    private javaxt.io.Directory getWebDirectory(int option){
        if (option!=3) return target;
        return getDirectory(new javaxt.io.Directory(target + webDir));
    }


  //**************************************************************************
  //** setMinify
  //**************************************************************************
  /** If false, scripts are bundled but not minified. Default is true.
   */
    public void setMinify(boolean minify){
        this.minify = minify;
    }


  //**************************************************************************
  //** setClean
  //**************************************************************************
  /** If true, files in the output directory that are not part of the deployment
   *  are deleted after everything was copied. Dotfiles, links, and files that
   *  are excluded (see exclude) are never deleted. For web services, only jar
   *  files are deleted. Nothing is deleted the first time something is deployed
   *  to a directory that has other files in it. Default is false.
   */
    public void setClean(boolean clean){
        this.clean = clean;
    }


  //**************************************************************************
  //** include
  //**************************************************************************
  /** Used to deploy a script that is not sourced in an html page or a manifest
   *  (e.g. a web worker).
   *  @param path Path to the script, relative to the web directory
   */
    public void include(String path){
        includes.add(normalize(path));
    }


  //**************************************************************************
  //** exclude
  //**************************************************************************
  /** Used to skip a file or a directory. Note that a script that is sourced in
   *  a page or a manifest is always deployed, unless it's sourced using a
   *  wildcard.
   *  @param path Path to the file or directory, relative to the web directory
   */
    public void exclude(String path){
        excludes.add(normalize(path).toLowerCase());
    }


  //**************************************************************************
  //** run
  //**************************************************************************
  /** Used to deploy the web app and/or the web services
   *  @param option 1 = Web App, 2 = Web Services, 3 = Both. The web app or the
   *  web services are copied directly to the output directory. If both are
   *  deployed, the web app is copied to a subdirectory (see setWebDir).
   */
    public void run(int option) throws Exception {
        if (option<1 || option>3) throw new IllegalArgumentException("Invalid option: " + option);
        boolean deployWebApp = option==1 || option==3;
        boolean deployWebServices = option==2 || option==3;


      //Generate everything before updating the output directory so errors
      //don't result in a partial deployment
        TreeMap<String, javaxt.io.File> jars = null;
        if (deployWebServices) jars = getJars();
        if (deployWebApp) packageWebApp(getWebDirectory(option));


      //Update the output directory
        if (deployWebApp) copyWebApp();
        if (deployWebServices) copyJars(jars);
        log("\r\nDone!");
    }


  //**************************************************************************
  //** packageWebApp
  //**************************************************************************
  /** Used to generate the scripts, html files, and manifests
   */
    private void packageWebApp(javaxt.io.Directory output) throws Exception {
        log("\r\nPackaging Web App...");
        input = getDirectory(new javaxt.io.Directory(project + "web"));
        this.output = output;
        validate();

        bundles.clear();
        documents.clear();
        bundled.clear();
        pageScripts.clear();
        modules.clear();

        addPages();
        addModules();
        for (String path : includes) addScript(path);
        minify();
    }


  //**************************************************************************
  //** copyWebApp
  //**************************************************************************
  /** Used to update the output directory
   */
    private void copyWebApp() throws Exception {
        log("\r\nDeploying Web App to " + output);


      //Get list of existing files. Ignore dotfiles and anything excluded by the
      //user because they might be specific to the server.
        boolean wasDeployed = new javaxt.io.File(output + LOG_FILE).exists();
        boolean hasJars = new javaxt.io.File(output + JAR_LOG_FILE).exists();
        TreeSet<String> existing = new TreeSet<>();
        for (String path : getFiles(output)){
            if (!isHidden(path) && !isExcludedByUser(path)) existing.add(path);
        }


      //Copy files
        TreeSet<String> deployed = new TreeSet<>();
        for (Bundle bundle : bundles.values()){
            write(bundle.path, bundle.text, existing);
            deployed.add(bundle.path);
        }
        for (String path : documents.keySet()){
            write(path, documents.get(path), existing);
            deployed.add(path);
        }
        deployed.addAll(copyFiles());
        write(output, LOG_FILE, String.join("\n", deployed) + "\n");


      //Delete files that are no longer needed
        String reason = null;
        if (hasJars) reason = "the directory is also used for web services";
        else if (!wasDeployed) reason = "this is the first deployment to this directory (run again to delete)";
        cleanUp(output, existing, deployed, reason);
    }


  //**************************************************************************
  //** getJars
  //**************************************************************************
  /** Returns the jar files found in the "dist" directory, including any
   *  subdirectories (e.g. "lib"), by path
   */
    private TreeMap<String, javaxt.io.File> getJars(){
        javaxt.io.Directory dist = getDirectory(new javaxt.io.Directory(project + "dist"));
        TreeMap<String, javaxt.io.File> jars = new TreeMap<>();
        if (dist.exists()){
            int x = dist.toString().length();
            for (javaxt.io.File file : dist.getFiles("*.jar", true)){
                jars.put(file.toString().substring(x).replace("\\", "/"), file);
            }
        }
        if (jars.isEmpty()) throw new IllegalArgumentException("No jar files found in " + dist);

        String out = getRealPath(target).toLowerCase();
        if (out.startsWith(getRealPath(dist).toLowerCase()) || out.equals(getRealPath(project).toLowerCase())){
            throw new IllegalArgumentException("Invalid output directory: " + target);
        }
        return jars;
    }


  //**************************************************************************
  //** copyJars
  //**************************************************************************
  /** Used to copy jar files to the output directory if they are newer than the
   *  files in the output directory or if the size is different
   */
    private void copyJars(TreeMap<String, javaxt.io.File> jars) throws Exception {
        log("\r\nDeploying Web Services to " + target);


      //Get list of existing jar files in the directories that we're updating.
      //Ignore all other files (e.g. config files, keystores, logs).
        boolean wasDeployed = new javaxt.io.File(target + JAR_LOG_FILE).exists();
        TreeSet<String> dirs = new TreeSet<>();
        for (String path : jars.keySet()) dirs.add(path.substring(0, path.lastIndexOf("/")+1));
        TreeSet<String> existing = new TreeSet<>();
        for (String path : getFiles(target)){
            if (!path.toLowerCase().endsWith(".jar")) continue;
            if (dirs.contains(path.substring(0, path.lastIndexOf("/")+1))) existing.add(path);
        }


      //Copy files
        int numFiles = 0;
        for (String path : jars.keySet()){
            javaxt.io.File file = jars.get(path);
            javaxt.io.File copyTo = new javaxt.io.File(target + path);
            if (!copyTo.exists() || file.getSize()!=copyTo.getSize() ||
                file.getLastModifiedTime().after(copyTo.getLastModifiedTime())){
                if (!file.copyTo(copyTo, true)) throw new Exception("Failed to copy " + file);
                log("  + " + path);
                numFiles++;
            }
        }
        log("  Copied " + numFiles + " files");
        write(target, JAR_LOG_FILE, String.join("\n", jars.keySet()) + "\n");


      //Delete files that are no longer needed
        String reason = null;
        if (!wasDeployed) reason = "this is the first deployment to this directory (run again to delete)";
        cleanUp(target, existing, jars.keySet(), reason);
    }


  //**************************************************************************
  //** Bundle
  //**************************************************************************
  /** A generated script with one or more source files
   */
    private class Bundle {
        private String path;
        private List<String> files;
        private String text;
        private Bundle(String path, List<String> files){
            this.path = path;
            this.files = files;
        }
    }


  //**************************************************************************
  //** validate
  //**************************************************************************
    private void validate() throws Exception {
        if (!input.exists()) throw new IllegalArgumentException("Directory not found: " + input);
        String in = getRealPath(input).toLowerCase();
        String out = getRealPath(output).toLowerCase();
        if (in.startsWith(out) || out.startsWith(in)){
            throw new IllegalArgumentException("The web directory and the output directory " +
            "cannot contain each other: " + input + ", " + output);
        }
    }


  //**************************************************************************
  //** getRealPath
  //**************************************************************************
  /** Returns the path to a directory with links and junctions resolved. The
   *  directory doesn't have to exist.
   */
    private static String getRealPath(javaxt.io.Directory directory){
        String path = directory.toString();
        for (int i=0; i<50; i++){
            javaxt.io.Directory dir = new javaxt.io.Directory(path);
            while (dir!=null && !dir.isLink()) dir = dir.getParentDirectory();
            if (dir==null) return path;
            path = new javaxt.io.Directory(dir.getLink()) + path.substring(dir.toString().length());
        }
        throw new IllegalArgumentException("Too many links: " + directory);
    }


  //**************************************************************************
  //** getDirectory
  //**************************************************************************
  /** Returns a directory with an absolute path and no relative elements (e.g.
   *  "..") so that we can compare paths
   */
    private static javaxt.io.Directory getDirectory(javaxt.io.Directory dir){
        try{
            return new javaxt.io.Directory(dir.toFile().getCanonicalPath());
        }
        catch(Exception e){
            throw new IllegalArgumentException("Invalid directory: " + dir);
        }
    }


  //**************************************************************************
  //** addPages
  //**************************************************************************
  /** Used to bundle the scripts sourced in the html files found in the input
   *  directory. A page only loads its own scripts, in the same order as the
   *  original page. Only consecutive scripts from the same directory are
   *  combined. The first bundle is named after the directory (e.g.
   *  "lib/javaxt.js"). If there are others, they include the name of the page
   *  (e.g. "lib/javaxt.login.js"). Pages with the same scripts share a bundle.
   *  If there's only one script, the page links to it directly.
   */
    private void addPages() throws Exception {

        LinkedHashMap<String, javaxt.html.Element> pages = new LinkedHashMap<>();
        HashMap<String, ArrayList<Group>> pageGroups = new HashMap<>();
        for (javaxt.io.File file : input.getFiles("*.html")){
            String fileName = file.getName();
            if (isExcluded(fileName)) continue;

            String html = file.getText("UTF-8");
            javaxt.html.Element el = new javaxt.html.Parser(html).getElementByTagName("html");
            if (el==null){
                documents.put(fileName, html);
                continue;
            }
            pages.put(fileName, el);


          //Group scripts in the head by directory. Deploy other scripts as is.
            ArrayList<Group> groups = new ArrayList<>();
            for (javaxt.html.Element child : el.getChildNodes()){
                if (child.getName().equalsIgnoreCase("head")){
                    groups.addAll(getGroups(child.getChildNodes(), fileName));
                }
                else{
                    for (javaxt.html.Element node : child.getElementsByTagName("script")){
                        String path = getScriptPath(node, fileName);
                        if (path==null) continue;
                        pageScripts.add(path);
                        addScript(path);
                    }
                }
            }
            pageGroups.put(fileName, groups);
        }
        if (documents.isEmpty() && pages.isEmpty()){
            throw new IllegalArgumentException("No html files found in " + input);
        }


      //Name the bundles
        HashSet<String> dirs = new HashSet<>();
        HashMap<ArrayList<String>, String> names = new HashMap<>();
        for (String fileName : pages.keySet()){
            String page = fileName.substring(0, fileName.lastIndexOf("."));
            for (Group group : pageGroups.get(fileName)){
                if (group.files.size()<2 || names.containsKey(group.files)) continue;
                String dir = group.dir;
                String name = dir.isEmpty() ? "core" : dir.substring(0, dir.length()-1);
                String path = name + ".js";
                if (!dirs.add(dir)){
                    path = name + "." + page + ".js";
                    int n = 2;
                    while (names.containsValue(path)){
                        path = name + "." + page + n + ".js";
                        n++;
                    }
                }
                names.put(group.files, path);
            }
        }


      //Generate html
        for (String fileName : pages.keySet()){
            log("\r\n" + fileName);
            for (Group group : pageGroups.get(fileName)){
                if (group.files.size()==1){
                    group.path = group.files.get(0);
                    addScript(group.path);
                    log("  " + group.path);
                }
                else{
                    group.path = names.get(group.files);
                    addBundle(group.path, group.files);
                    log("  " + group.path + " (" + group.files.size() + " files)");
                }
            }
            documents.put(fileName, getHtml(pages.get(fileName), pageGroups.get(fileName)));
        }
    }


  //**************************************************************************
  //** Group
  //**************************************************************************
  /** Consecutive scripts from the same directory in the head of an html page
   */
    private class Group {
        private String dir;
        private ArrayList<String> files = new ArrayList<>();
        private int idx; //index of the last node with a script
        private String path;
        private Group(String dir){
            this.dir = dir;
        }
    }


  //**************************************************************************
  //** getGroups
  //**************************************************************************
  /** Returns the scripts in the head of an html page, in the order they are
   *  executed. Wildcards are expanded the same way as the FileManager: scripts
   *  that are explicitly sourced in the head are left out so that pages can
   *  override the order.
   */
    private ArrayList<Group> getGroups(javaxt.html.Element[] nodes, String fileName) throws Exception {

      //Find scripts that are explicitly sourced
        HashSet<String> explicit = new HashSet<>();
        for (javaxt.html.Element node : nodes){
            if (!node.getName().equalsIgnoreCase("script")) continue;
            String path = getScriptPath(node, null);
            if (path!=null) explicit.add(path);
        }


      //Group scripts
        ArrayList<Group> groups = new ArrayList<>();
        HashSet<String> paths = new HashSet<>();
        Group group = null;
        for (int i=0; i<nodes.length; i++){
            javaxt.html.Element node = nodes[i];
            if (!node.getName().equalsIgnoreCase("script")) continue;


          //Deploy scripts that can't be bundled. Note that these scripts don't
          //affect the order of the other scripts.
            if (!canBundle(node)){
                String path = getScriptPath(node, fileName);
                if (path!=null){
                    pageScripts.add(path);
                    addScript(path);
                }
                continue;
            }


          //Get scripts. If it's an inline script, or if the script is hosted
          //somewhere else, start a new group so that the order doesn't change.
            ArrayList<String> scripts = new ArrayList<>();
            if (isWildcard(node)){
                for (String path : getWildcardFiles(node.getAttribute("src"), fileName)){
                    if (!explicit.contains(path)) scripts.add(path);
                }
            }
            else{
                String path = getScriptPath(node, fileName);
                if (path!=null) scripts.add(path);
                else group = null;
            }


          //Update groups
            for (String path : scripts){
                if (!paths.add(path)) continue;
                pageScripts.add(path);
                bundled.add(path);
                String dir = path.substring(0, path.lastIndexOf("/")+1);
                if (group==null || !group.dir.equals(dir)){
                    group = new Group(dir);
                    groups.add(group);
                }
                group.files.add(path);
                group.idx = i;
            }
        }
        return groups;
    }


  //**************************************************************************
  //** isWildcard
  //**************************************************************************
  /** Returns true if a script tag has a wildcard (e.g. "app/*.js")
   */
    private static boolean isWildcard(javaxt.html.Element node){
        String src = node.getAttribute("src");
        return src!=null && src.contains("*") && !isExternal(src.trim());
    }


  //**************************************************************************
  //** getWildcardFiles
  //**************************************************************************
  /** Returns the scripts for a given wildcard (e.g. "app/*.js"), including
   *  scripts in subdirectories. Uses the same method as the FileManager so the
   *  scripts are in the same order. ES modules are deployed but not returned.
   *  They can't be sourced using a wildcard, but might be imported by another
   *  script.
   *  @param src Path with a wildcard. Like the FileManager, only supports
   *  wildcards in file names (e.g. "app/*.js" but not "app/a*.js").
   *  @param name Name of the page or manifest used to log warnings
   */
    private ArrayList<String> getWildcardFiles(String src, String name) throws Exception {
        ArrayList<String> paths = new ArrayList<>();
        src = src.trim().replace("\\", "/");
        int idx = src.indexOf("*");
        String pattern = src.substring(idx);
        String path = src.substring(0, idx);
        boolean isValid = (path.isEmpty() || path.endsWith("/")) && !pattern.contains("/");
        path = isValid ? resolve(path) : null;
        if (path!=null){
            javaxt.io.Directory dir = path.isEmpty() ? input : new javaxt.io.Directory(input + path);
            for (javaxt.io.File file : dir.getFiles(pattern, true)){
                String p = getPath(file);
                if (isHidden(p) || isExcludedByUser(p)) continue;
                if (isModule(p)){
                    log("NOTE: " + p + " is an ES module so " + name + " can't source it using " + src);
                    addScript(p);
                }
                else paths.add(p);
            }
        }
        if (paths.isEmpty()) log("WARNING: " + name + " sources missing scripts: " + src);
        return paths;
    }


  //**************************************************************************
  //** isModule
  //**************************************************************************
  /** Returns true if a script is an ES module
   */
    private boolean isModule(String path){
        Boolean isModule = modules.get(path);
        if (isModule==null){
            isModule = JSMinifier.isModule(new javaxt.io.File(input + path).getText("UTF-8"));
            modules.put(path, isModule);
        }
        return isModule;
    }


  //**************************************************************************
  //** getHtml
  //**************************************************************************
  /** Returns an html page with links to the bundles
   */
    private String getHtml(javaxt.html.Element html, ArrayList<Group> groups){
        String attr = html.getAttributes();
        if (attr==null) attr = "";
        StringBuilder str = new StringBuilder();
        if (!attr.contains("xmlns=")) str.append("<!DOCTYPE html>\r\n");
        str.append("<html");
        if (!attr.trim().isEmpty()){
            str.append(" ");
            str.append(attr);
        }
        str.append(">\r\n");

        for (javaxt.html.Element el : html.getChildNodes()){
            if (el.getName().equalsIgnoreCase("head")){
                str.append("<head>\r\n");
                javaxt.html.Element[] nodes = el.getChildNodes();
                for (int i=0; i<nodes.length; i++){
                    javaxt.html.Element node = nodes[i];
                    String nodeName = node.getName().toLowerCase();
                    if (nodeName.equals("!--")) continue;

                    boolean skip = false;
                    if (nodeName.equals("script") && canBundle(node)){
                        skip = isWildcard(node) || getScriptPath(node, null)!=null; //replaced with a link
                    }
                    if (!skip){
                        str.append("  ");
                        str.append(node.toString());
                        str.append("\r\n");
                    }

                    for (Group group : groups){
                        if (group.idx!=i) continue;
                        str.append("  <script type=\"text/javascript\" src=\"");
                        str.append(group.path);
                        str.append("\"></script>\r\n");
                    }
                }
                str.append("</head>\r\n");
            }
            else{
                str.append(el.toString());
                str.append("\r\n");
            }
        }
        str.append("</html>");
        return str.toString();
    }


  //**************************************************************************
  //** getScriptPath
  //**************************************************************************
  /** Returns the path to a script sourced in an html page, relative to the
   *  input directory. Returns null if the script is inline, hosted somewhere
   *  else, or missing.
   *  @param fileName Name of the html page used to log missing scripts. If
   *  null, missing scripts are not logged.
   */
    private String getScriptPath(javaxt.html.Element node, String fileName){
        String src = node.getAttribute("src");
        if (src==null) return null;
        src = src.trim();
        if (src.isEmpty() || isExternal(src)) return null;
        String path = getRelativePath(src);
        if (path==null && fileName!=null){
            log("WARNING: " + fileName + " sources a missing script: " + src);
        }
        return path;
    }


  //**************************************************************************
  //** getRelativePath
  //**************************************************************************
  /** Returns the path to an existing file, relative to the input directory.
   *  Returns null if the file doesn't exist or is in another directory.
   */
    private String getRelativePath(String src){
        int idx = src.indexOf("?");
        if (idx>-1) src = src.substring(0, idx);
        idx = src.indexOf("#");
        if (idx>-1) src = src.substring(0, idx);
        if (src.contains("*")) return null;

        String path = resolve(src);
        if (path==null || path.isEmpty()) return null;
        return new javaxt.io.File(input + path).exists() ? path : null;
    }


  //**************************************************************************
  //** resolve
  //**************************************************************************
  /** Returns a path relative to the input directory, without any relative
   *  elements (e.g. ".."). Returns null if the path is in another directory.
   */
    private static String resolve(String src){
        ArrayList<String> arr = new ArrayList<>();
        for (String str : normalize(src).split("/")){
            if (str.isEmpty() || str.equals(".")) continue;
            if (str.equals("..")){
                if (arr.isEmpty()) return null;
                arr.remove(arr.size()-1);
            }
            else arr.add(str);
        }
        return String.join("/", arr);
    }


  //**************************************************************************
  //** canBundle
  //**************************************************************************
  /** Returns true if a script in an html page can be combined with others.
   *  ES modules and scripts that are loaded asynchronously can't.
   */
    private static boolean canBundle(javaxt.html.Element node){
        String type = node.getAttribute("type");
        if (type!=null && !type.trim().isEmpty() && !type.toLowerCase().contains("javascript")) return false;
        String attr = " " + node.getAttributes() + " ";
        return !attr.toLowerCase().matches("(?s).*\\s(async|defer)[\\s=/].*");
    }


  //**************************************************************************
  //** addModules
  //**************************************************************************
  /** Used to bundle the scripts listed in the application manifests. Scripts
   *  that are only used by one module are combined into a file next to the
   *  manifest (e.g. "app/orders/orders.js"). Scripts used by several modules
   *  are combined with other scripts used by the same modules (e.g.
   *  "app/shared/customers-orders.js"). So every script is in exactly one
   *  bundle and is only executed once, no matter which module is loaded first.
   */
    private void addModules() throws Exception {

      //Find manifests, sorted by module name
        TreeMap<String, String> manifests = new TreeMap<>(); //module name, path to directory
        HashMap<String, org.w3c.dom.Document> docs = new HashMap<>();
        for (javaxt.io.File file : input.getFiles("index.xml", true)){
            String path = getPath(file);
            if (isExcluded(path)) continue;
            org.w3c.dom.Document xml = javaxt.xml.DOM.createDocument(file.getText("UTF-8"));
            if (xml==null) throw new IllegalArgumentException("Invalid XML: " + path);
            if (!xml.getDocumentElement().getNodeName().equals("application")) continue;

            String dir = path.substring(0, path.lastIndexOf("/")+1);
            if (dir.isEmpty()) throw new IllegalArgumentException("Manifests must be in a subdirectory: " + path);
            String name = file.getParentDirectory().getName();
            if (manifests.containsKey(name)) throw new IllegalArgumentException(
                "Duplicate module name: " + manifests.get(name) + ", " + dir);
            manifests.put(name, dir);
            docs.put(name, xml);
        }
        if (manifests.isEmpty()) return;
        log("\r\nModules");


      //Get scripts
        HashMap<String, ArrayList<String>> scripts = new HashMap<>(); //scripts per module
        LinkedHashMap<String, TreeSet<String>> modules = new LinkedHashMap<>(); //modules per script
        for (String name : manifests.keySet()){
            ArrayList<String> list = new ArrayList<>();
            org.w3c.dom.NodeList nodes = docs.get(name).getElementsByTagName("script");
            for (int i=0; i<nodes.getLength(); i++){
                org.w3c.dom.Element node = (org.w3c.dom.Element) nodes.item(i);
                String src = node.getAttribute("src");
                if (src.isEmpty() || isExternal(src)) continue;
                String manifest = manifests.get(name) + "index.xml";
                ArrayList<String> paths = new ArrayList<>();
                if (src.contains("*")) paths = getWildcardFiles(src, manifest);
                else{
                    String path = getRelativePath(src);
                    if (path==null) log("  WARNING: " + manifest + " lists a missing script: " + src);
                    else paths.add(path);
                }

                for (String path : paths){
                    if (pageScripts.contains(path)){
                        log("  WARNING: " + path + " is listed in " + manifest +
                            " and in an html page. It may be executed twice.");
                    }
                    if (!list.contains(path)) list.add(path);
                    TreeSet<String> names = modules.get(path);
                    if (names==null){
                        names = new TreeSet<>();
                        modules.put(path, names);
                    }
                    names.add(name);
                }
            }
            scripts.put(name, list);
        }


      //Create bundles
        String shared = getCommonDirectory(manifests.values()) + "shared/";
        HashMap<String, String> bundlePaths = new HashMap<>(); //bundle per script
        LinkedHashMap<String, ArrayList<String>> files = new LinkedHashMap<>();
        for (String script : modules.keySet()){
            TreeSet<String> names = modules.get(script);
            String path;
            if (names.size()==1) path = manifests.get(names.first()) + names.first() + ".js";
            else path = shared + String.join("-", names) + ".js";

            ArrayList<String> list = files.get(path);
            if (list==null){
                list = new ArrayList<>();
                files.put(path, list);
            }
            list.add(script);
            bundlePaths.put(script, path);
            bundled.add(script);
        }
        for (String path : files.keySet()) addBundle(path, files.get(path));


      //Update manifests. List the shared bundles first and the module last.
        for (String name : manifests.keySet()){
            ArrayList<String> list = scripts.get(name);
            String own = manifests.get(name) + name + ".js";
            LinkedHashSet<String> links = new LinkedHashSet<>();
            for (String script : list){
                String path = bundlePaths.get(script);
                if (!path.equals(own)) links.add(path);
            }
            if (files.containsKey(own)) links.add(own);

            ArrayList<String> order = new ArrayList<>();
            for (String path : links) order.addAll(files.get(path));
            order.retainAll(list);
            if (!order.equals(list)){
                log("  NOTE: " + manifests.get(name) + "index.xml: the scripts load in a different order " +
                "(shared scripts first)");
            }

            String path = manifests.get(name) + "index.xml";
            documents.put(path, getManifest(docs.get(name), links));
            log("  " + path + ": " + list.size() + " scripts -> " + String.join(", ", links));
        }
    }


  //**************************************************************************
  //** getManifest
  //**************************************************************************
  /** Returns an application manifest with links to the bundles
   */
    private static String getManifest(org.w3c.dom.Document xml, Collection<String> links){
        StringBuilder str = new StringBuilder();
        str.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\r\n");
        str.append("<application" + getAttributes(xml.getDocumentElement()) + ">\r\n<includes>\r\n");

        org.w3c.dom.Node includes = xml.getElementsByTagName("includes").item(0);
        if (includes!=null){
            org.w3c.dom.NodeList nodes = includes.getChildNodes();
            for (int i=0; i<nodes.getLength(); i++){
                org.w3c.dom.Node node = nodes.item(i);
                if (node.getNodeType()!=org.w3c.dom.Node.ELEMENT_NODE) continue;
                if (node.getNodeName().equals("script")){
                    String src = ((org.w3c.dom.Element) node).getAttribute("src");
                    if (!isExternal(src)) continue; //replaced with a link
                }
                str.append("<" + node.getNodeName() + getAttributes(node) + "></" + node.getNodeName() + ">\r\n");
            }
        }
        for (String path : links){
            str.append("<script type=\"text/javascript\" src=\"" + escape(path) + "\"></script>\r\n");
        }
        str.append("</includes>\r\n</application>\r\n");
        return str.toString();
    }


  //**************************************************************************
  //** getAttributes
  //**************************************************************************
  /** Returns the attributes of an xml node as text. Note that the getText()
   *  method in javaxt.xml.DOM doesn't escape attributes.
   */
    private static String getAttributes(org.w3c.dom.Node node){
        StringBuilder str = new StringBuilder();
        org.w3c.dom.NamedNodeMap attrs = node.getAttributes();
        for (int i=0; i<attrs.getLength(); i++){
            org.w3c.dom.Node attr = attrs.item(i);
            str.append(" " + attr.getNodeName() + "=\"" + escape(attr.getNodeValue()) + "\"");
        }
        return str.toString();
    }


  //**************************************************************************
  //** getCommonDirectory
  //**************************************************************************
  /** Returns the closest directory that contains all the module directories
   */
    private static String getCommonDirectory(Collection<String> dirs){
        String common = null;
        for (String dir : dirs){
            String parent = dir.substring(0, dir.lastIndexOf("/", dir.length()-2)+1);
            if (common==null) common = parent;
            while (!parent.startsWith(common)){
                common = common.substring(0, common.lastIndexOf("/", common.length()-2)+1);
            }
        }
        return common;
    }


  //**************************************************************************
  //** addScript
  //**************************************************************************
  /** Used to deploy a script that isn't combined with other scripts
   */
    private void addScript(String path){
        String p = getRelativePath(path);
        if (p==null) throw new IllegalArgumentException("Script not found: " + path);
        addBundle(p, Collections.singletonList(p));
        bundled.add(p);
    }


  //**************************************************************************
  //** addBundle
  //**************************************************************************
    private void addBundle(String path, List<String> files){
        for (String p : bundles.keySet()){
            if (!p.equalsIgnoreCase(path)) continue;
            if (p.equals(path) && bundles.get(p).files.equals(files)) return;
            throw new IllegalArgumentException(
            "Can't create \"" + path + "\" because there's another script with the same name");
        }
        bundles.put(path, new Bundle(path, files));
    }


  //**************************************************************************
  //** minify
  //**************************************************************************
  /** Used to generate the contents of the bundles. Throws an exception if any
   *  of the scripts can't be minified (e.g. syntax errors) because a script
   *  with a syntax error breaks all the other scripts in the bundle.
   */
    private void minify(){
        log("\r\n" + (minify ? "Minifying" : "Combining") + " scripts...");
        long in = 0, out = 0;
        int numScripts = 0, numMinified = 0; //numMinified = already minified
        LinkedHashSet<String> errors = new LinkedHashSet<>();
        for (Bundle bundle : bundles.values()){
            StringBuilder str = new StringBuilder();
            for (String path : bundle.files){
                String src = new javaxt.io.File(input + path).getText("UTF-8");
                in += src.length();
                if (minify && !(bundle.files.size()==1 && isModule(path))){ //ES modules are deployed as is
                    String fileName = path.substring(path.lastIndexOf("/")+1);
                    numScripts++;
                    if (JSMinifier.isMinified(src, fileName)) numMinified++;
                    try{
                        src = JSMinifier.minify(src, fileName);
                    }
                    catch(IllegalArgumentException e){
                        errors.add(path + ": " + e.getMessage());
                    }
                }
                src = src.trim();
                if (bundle.files.size()>1){

                  //Don't let the first script turn on strict mode for all the others
                    if (str.length()==0 && isStrict(src)) str.append(";");

                  //Add semicolon in case a script doesn't end with one. The last
                  //line might be a comment (e.g. "//# sourceMappingURL").
                    str.append(src);
                    if (src.substring(src.lastIndexOf("\n")+1).contains("//")) str.append("\n");
                    str.append(";\n");
                }
                else str.append(src);
            }
            bundle.text = str.toString();
            out += str.length();
        }
        if (!errors.isEmpty()) throw new IllegalArgumentException(
            "Failed to minify " + errors.size() + (errors.size()==1 ? " script" : " scripts") +
            ". Nothing was deployed.\r\n  " + String.join("\r\n  ", errors)
        );
        log("  " + bundles.size() + " files, " + (in/1024) + "KB -> " + (out/1024) + "KB" + (minify ?
        " (" + numScripts + " scripts, " + numMinified + " already minified)" : ""));
    }


  //**************************************************************************
  //** getFiles
  //**************************************************************************
  /** Returns the relative paths of all the files in a directory. Links and
   *  junctions are ignored, along with the files in linked directories, because
   *  they might be used by something else.
   */
    private static TreeSet<String> getFiles(javaxt.io.Directory dir) throws Exception {
        final TreeSet<String> paths = new TreeSet<>();
        if (!dir.exists()) return paths;
        final Path root = Paths.get(dir.toString()).toRealPath(); //the directory itself can be a link
        Files.walkFileTree(root, new SimpleFileVisitor<Path>(){
            public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attr){
                if (!path.equals(root) && isLink(attr)) return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }
            public FileVisitResult visitFile(Path path, BasicFileAttributes attr){
                if (!isLink(attr)) paths.add(root.relativize(path).toString().replace("\\", "/"));
                return FileVisitResult.CONTINUE;
            }
            public FileVisitResult visitFileFailed(Path path, java.io.IOException e){
                return FileVisitResult.CONTINUE;
            }
        });
        return paths;
    }


  //**************************************************************************
  //** isLink
  //**************************************************************************
  /** Returns true for symbolic links and junctions. Note that in Java, a
   *  junction is a directory and "other".
   */
    private static boolean isLink(BasicFileAttributes attr){
        return attr.isSymbolicLink() || attr.isOther();
    }


  //**************************************************************************
  //** isSameFile
  //**************************************************************************
  /** Returns true if two paths are the same file (e.g. "Orders.js" and
   *  "orders.js" are the same file on Windows but not on Linux)
   */
    private static boolean isSameFile(javaxt.io.Directory dir, String a, String b){
        try{
            return a.equalsIgnoreCase(b) && Files.isSameFile(Paths.get(dir + a), Paths.get(dir + b));
        }
        catch(Exception e){
            return false;
        }
    }


  //**************************************************************************
  //** cleanUp
  //**************************************************************************
  /** Used to delete files that are not part of the deployment. Called after
   *  everything was successfully deployed. Files are deleted if the "clean"
   *  option is set or if the user says so. Otherwise, they are only logged.
   *  @param dir Output directory
   *  @param existing Files found in the directory before the deployment
   *  @param deployed Files that are part of the deployment
   *  @param reason Reason why files can't be deleted automatically, or null
   */
    private void cleanUp(javaxt.io.Directory dir, Set<String> existing, Set<String> deployed, String reason){

      //Find files that are not part of the deployment
        HashMap<String, String> names = new HashMap<>();
        for (String path : deployed) names.put(path.toLowerCase(), path);
        TreeSet<String> orphans = new TreeSet<>();
        for (String path : existing){
            if (deployed.contains(path)) continue;
            String name = names.get(path.toLowerCase());
            if (name!=null && isSameFile(dir, path, name)) continue;
            if (new javaxt.io.File(dir + path).exists()) orphans.add(path);
        }
        if (orphans.isEmpty()) return;


      //Log files
        log("\r\nThere " + (orphans.size()==1 ? "is 1 file" : "are " + orphans.size() + " files") + " in " +
        dir + " that " + (orphans.size()==1 ? "is" : "are") + " not part of this deployment:");
        int n = 0;
        for (String path : orphans){
            if (n==50){
                log("  ... and " + (orphans.size()-n) + " more");
                break;
            }
            log("  " + path);
            n++;
        }


      //Check whether to delete the files
        boolean delete = clean && reason==null;
        if (!delete){
            if (clean) log("Can't delete automatically because " + reason + ".");
            if (interactive){
                try{
                    delete = ask("\r\nDo you want to delete " + (orphans.size()==1 ? "this file" : "these files") + "? [y/N] ", false);
                }
                catch(IllegalArgumentException e){} //no input
            }
            else if (!clean) log("Use \"-clean\" to delete.");
        }
        if (!delete) return;


      //Delete files and any directories left empty
        n = 0;
        Path root = Paths.get(dir.toString());
        for (String path : orphans){
            Path file = Paths.get(dir + path);
            try{
                Files.delete(file);
                n++;
            }
            catch(Exception e){
                log("  WARNING: Failed to delete " + path);
                continue;
            }
            try{
                Path parent = file.getParent();
                while (!parent.equals(root)){
                    Files.delete(parent); //throws an exception if it's not empty
                    parent = parent.getParent();
                }
            }
            catch(Exception e){}
        }
        log("Deleted " + n + (n==1 ? " file" : " files"));
    }


  //**************************************************************************
  //** isStrict
  //**************************************************************************
  /** Returns true if a script starts with "use strict"
   */
    private static boolean isStrict(String src){
        while (true){
            src = src.trim();
            int idx;
            if (src.startsWith("//")) idx = src.indexOf("\n");
            else if (src.startsWith("/*")) idx = src.indexOf("*/")+1;
            else return src.startsWith("\"use strict\"") || src.startsWith("'use strict'");
            if (idx<1) return false;
            src = src.substring(idx+1);
        }
    }


  //**************************************************************************
  //** copyFiles
  //**************************************************************************
  /** Used to copy files that are not generated (images, stylesheets, etc) if
   *  they are newer than the files in the output directory. Skips scripts and
   *  empty files. Returns the paths of the files, including files that didn't
   *  need to be copied.
   */
    private TreeSet<String> copyFiles() throws Exception {
        TreeSet<String> paths = new TreeSet<>();
        log("\r\nCopying files...");
        int x = input.toString().length();
        int numFiles = 0;
        for (javaxt.io.File file : input.getFiles(true)){
            String path = file.toString().substring(x).replace("\\", "/");
            if (documents.containsKey(path) || bundled.contains(path) || isExcluded(path)) continue;

            String ext = file.getExtension().toLowerCase();
            if (ext.equals("js") || ext.equals("html") || file.getSize()==0){
                log("  Skipped " + path);
                continue;
            }

            javaxt.io.File copyTo = new javaxt.io.File(output + path);
            if (!copyTo.exists() || file.getLastModifiedTime().after(copyTo.getLastModifiedTime())){
                if (!file.copyTo(copyTo, true)) throw new Exception("Failed to copy " + file);
                log("  + " + path);
                numFiles++;
            }
            paths.add(path);
        }
        log("  Copied " + numFiles + " files");
        return paths;
    }


  //**************************************************************************
  //** isExcluded
  //**************************************************************************
  /** Returns true if a file should be skipped. Skips dotfiles and anything in a
   *  directory that starts with a dot (e.g. ".svn"), files in "test" and "src"
   *  directories, "!README.TXT" files, and anything excluded by the user. Note
   *  that ".well-known" is a standard directory for files that are served.
   */
    private boolean isExcluded(String path){
        if (isExcludedByUser(path)) return true;
        path = path.toLowerCase();
        if (path.endsWith(".org")) return true;
        if (isHidden(path) && !path.startsWith(".well-known/")) return true;
        String[] arr = path.split("/");
        for (int i=0; i<arr.length-1; i++){
            if (arr[i].equals("test") || arr[i].equals("src")) return true;
        }
        return arr[arr.length-1].equals("!readme.txt");
    }


  //**************************************************************************
  //** isExcludedByUser
  //**************************************************************************
    private boolean isExcludedByUser(String path){
        path = path.toLowerCase();
        for (String exclude : excludes){
            if (path.equals(exclude) || path.startsWith(exclude + "/")) return true;
        }
        return false;
    }


  //**************************************************************************
  //** isHidden
  //**************************************************************************
  /** Returns true if a file, or any of its directories, starts with a dot
   */
    private static boolean isHidden(String path){
        return path.startsWith(".") || path.contains("/.");
    }


  //**************************************************************************
  //** write
  //**************************************************************************
  /** Used to write a file to the output directory if it has changed
   *  @param existing Files found in the directory. On Windows, file names are
   *  not case sensitive so an old "Orders.js" has to be deleted to create a file
   *  called "orders.js".
   */
    private void write(String path, String text, Set<String> existing) throws Exception {
        if (!existing.contains(path)){
            for (String p : existing){
                if (isSameFile(output, p, path)){
                    Files.delete(Paths.get(output + p));
                    break;
                }
            }
        }
        write(output, path, text);
    }

    private static void write(javaxt.io.Directory dir, String path, String text) throws Exception {
        javaxt.io.File file = new javaxt.io.File(dir + path);
        if (file.exists() && text.equals(file.getText("UTF-8"))) return;
        file.write(text, "UTF-8");
        if (!text.equals(file.getText("UTF-8"))) throw new Exception("Failed to write " + file);
    }


  //**************************************************************************
  //** Utils
  //**************************************************************************
    private String getPath(javaxt.io.File file){
        return file.toString().substring(input.toString().length()).replace("\\", "/");
    }

    private static boolean isExternal(String src){
        return src.startsWith("//") || src.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*");
    }

    private static String normalize(String path){
        path = path.trim().replace("\\", "/");
        while (path.startsWith("./")) path = path.substring(2);
        while (path.startsWith("/")) path = path.substring(1);
        while (path.endsWith("/")) path = path.substring(0, path.length()-1);
        return path;
    }

    private static String escape(String str){
        return str.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;");
    }

    private static List<String> split(String str){
        ArrayList<String> list = new ArrayList<>();
        if (str!=null){
            for (String s : str.split(",")){
                if (!s.trim().isEmpty()) list.add(s.trim());
            }
        }
        return list;
    }

    private static void log(String str){
        System.out.println(str);
    }
}
