/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2026 51 Degrees Mobile Experts Limited, Davidson House,
 * Forbury Square, Reading, Berkshire, United Kingdom RG1 3EU.
 *
 * This Original Work is licensed under the European Union Public Licence
 * (EUPL) v.1.2 and is subject to its terms as set out below.
 *
 * If a copy of the EUPL was not distributed with this file, You can obtain
 * one at https://opensource.org/licenses/EUPL-1.2.
 *
 * The 'Compatible Licences' set out in the Appendix to the EUPL (as may be
 * amended by the European Commission) shall be deemed incompatible for
 * the purposes of the Work and the provisions of the compatibility
 * clause in Article 5 of the EUPL shall not apply.
 *
 * If using the Work as, or as part of, a network application, by
 * including the attribution notice(s) required under Article 5 of the EUPL
 * in the end user terms of the application under an appropriate heading,
 * such notice(s) shall fulfill the requirements of that article.
 * ********************************************************************* */

package fiftyone.geolocation.web.examples.shared;

import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.core.StandardContext;
import org.apache.catalina.startup.Tomcat;

import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Scanner;
import java.util.function.Consumer;

/**
 * Create and start embedded Tomcat server for Servlet Web Examples
 */
public class EmbedTomcat {

    /** The running server. */
    public static Tomcat tomcat;

    /** Create a new instance. Every member is static. */
    public EmbedTomcat() {
    }

    /**
     * Utility to start Tomcat with the servlet supplied
     * @param servletName a name
     * @param urlPattern a mapping for the addresses the servlet will respond to
     * @param servlet an instantiated servlet
     * @param port the port to listen on
     * @return a server context
     * @throws LifecycleException if Tomcat could not start
     * @throws IOException if the temporary folder could not be created
     */
    public static Context startTomcat(String servletName, String urlPattern, HttpServlet servlet, int port) throws LifecycleException, IOException {
        tomcat = new Tomcat();
        tomcat.setBaseDir(Files.createTempDirectory("tomcat-").toFile().getAbsolutePath());
        tomcat.setPort(port);

        String contextPath = "";
        String docBase = new File(".").getAbsolutePath();

        Context context = tomcat.addContext(contextPath, docBase);

        tomcat.addServlet(contextPath, servletName, servlet);
        context.addServletMappingDecoded(urlPattern, servletName);

        //initialize webapp classloader
        if (Integer.parseInt(System.getProperty("java.version").split("\\.")[0]) <= 9) {
            context.setParentClassLoader(Thread.currentThread().getContextClassLoader());
            ((StandardContext) context).setDelegate(true);
        }

        tomcat.start();
        return context;
    }

    /**
     * Utility to shut Tomcat down
     */
    public static void stopTomcat() {
        try {
            tomcat.stop();
            tomcat.destroy();
        } catch (LifecycleException e) {
            // expected error on stopping
        }
    }

    /**
     * The folder that holds the path given, being the folder Java runs in
     * or the nearest folder above it that has the path below it. The
     * examples run from the repository root, as AGENTS.md says, and also
     * from location/ or from the example's own folder.
     * @param start the folder to start from
     * @param path a path from the repository root, such as
     *             "location/geo-location.web.examples/geo-location.web.examples.mvc/src/main/webapp"
     * @return the folder that holds the path, or null when no folder does
     */
    public static File findRoot(File start, String path) {
        for (File folder = start.getAbsoluteFile(); folder != null;
             folder = folder.getParentFile()) {
            if (new File(folder, path).isDirectory()) {
                return folder;
            }
        }
        return null;
    }

    /**
     * Utility to run a webapp in Tomcat at the server root address, wait
     * and then shut down
     * @param pathname path to the webapp folder from the repository root
     * @param workingDir where Tomcat should put its temp files etc, from
     *                   the repository root
     * @param port the port to listen on
     * @throws LifecycleException if Tomcat could not start or stop
     */
    public static void runWebApp(String pathname, String workingDir, int port) throws LifecycleException {
        runWebApp(pathname, workingDir, port, output -> { });
    }

    /**
     * Utility to run a webapp in Tomcat at the server root address, wait
     * and then shut down. The webapp folder is found from the folder Java
     * runs in, as {@link #findRoot} does.
     * @param pathname path to the webapp folder from the repository root
     * @param workingDir where Tomcat should put its temp files etc, from
     *                   the repository root
     * @param port the port to listen on
     * @param started writes what follows the address to browse to, such as
     *                the Find out more section
     * @throws LifecycleException if Tomcat could not start or stop
     */
    public static void runWebApp(String pathname, String workingDir, int port,
                                 Consumer<PrintStream> started) throws LifecycleException {
        File root = findRoot(new File("."), pathname);
        if (root == null) {
            throw new IllegalStateException("Could not find the folder '" +
                pathname + "' in the folder Java runs in or any folder " +
                "above it. Run the example from the repository root.");
        }
        useLogbackConfiguration(root);
        String contextPath = "";
        String webappDir = new File(root, pathname).getAbsolutePath();

        Tomcat tomcat = new Tomcat();
        tomcat.setBaseDir(new File(root, workingDir).getAbsolutePath());
        tomcat.setPort(port);

        tomcat.addWebapp(contextPath, webappDir);

        tomcat.start();
        waitForEnter(tomcat, port, started);
    }

    /**
     * Starts Tomcat with one page, served at every address, such as the
     * page that says how to get a resource key. The caller stops it.
     * @param html the page
     * @param workingDir where Tomcat should put its temp files etc
     * @param port the port to listen on, or 0 for any free port
     * @return the running server
     * @throws LifecycleException if Tomcat could not start
     */
    public static Tomcat startPage(String html, String workingDir, int port) throws LifecycleException {
        Tomcat server = new Tomcat();
        server.setBaseDir(workingDir);
        server.setPort(port);
        Context context = server.addContext("", new File(".").getAbsolutePath());
        Tomcat.addServlet(context, "page", new PageServlet(html));
        context.addServletMappingDecoded("/*", "page");
        server.getConnector();
        server.start();
        return server;
    }

    /**
     * Runs Tomcat with one page, as {@link #startPage} does, waits and then
     * shuts down.
     * @param html the page
     * @param workingDir where Tomcat should put its temp files etc
     * @param port the port to listen on
     * @param started writes what follows the address to browse to
     * @throws LifecycleException if Tomcat could not start or stop
     */
    public static void runPage(String html, String workingDir, int port,
                               Consumer<PrintStream> started) throws LifecycleException {
        File root = findRoot(new File("."), "logback.xml");
        if (root != null) {
            useLogbackConfiguration(root);
        }
        waitForEnter(startPage(html, workingDir, port), port, started);
    }

    private static void useLogbackConfiguration(File root) {
        System.setProperty("logback.configurationFile",
            new File(root, "logback.xml").getAbsolutePath());
    }

    private static void waitForEnter(Tomcat server, int port,
                                     Consumer<PrintStream> started) throws LifecycleException {
        System.out.format("Browse to http://localhost:%d using a 'private' window in your browser\n", port);
        // The prompt comes first, so the output ends with what started
        // writes, such as the Find out more section.
        System.out.println("Hit enter to stop tomcat.");
        started.accept(System.out);
        System.out.flush();
        new Scanner(System.in, "UTF-8").nextLine();
        server.stop();
    }

    /**
     * Serves the same page at every address.
     */
    private static final class PageServlet extends HttpServlet {
        private static final long serialVersionUID = 1L;

        /** The page. */
        private final String html;

        PageServlet(String html) {
            this.html = html;
        }

        @Override
        protected void doGet(HttpServletRequest request,
                             HttpServletResponse response) throws IOException {
            response.setContentType("text/html;charset=UTF-8");
            response.getOutputStream().write(
                html.getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Utility to run a servlet in Tomcat - wait and then shut down
     * @param servlet a servlet
     * @param workingDir where Tomcat should put its temp files etc
     * @param urlPattern where servlet should be relative to server root
     * @param port the port to listen on
     * @throws LifecycleException if Tomcat could not start or stop
     */
    public static void runServlet(HttpServlet servlet, String workingDir, String urlPattern, int port) throws LifecycleException {
        System.setProperty("logback.configurationFile", "./logback.xml");
        tomcat = new Tomcat();
        tomcat.setBaseDir(workingDir);
        tomcat.setPort(port);

        String contextPath = "";
        String docBase = new File(".").getAbsolutePath();

        Context context = tomcat.addContext(contextPath, docBase);

        tomcat.addServlet(contextPath, servlet.getClass().getSimpleName(), servlet);
        context.addServletMappingDecoded(urlPattern, servlet.getClass().getSimpleName());

        //initialize webapp classloader
        if (Integer.parseInt(System.getProperty("java.version").split("\\.")[0]) <= 9) {
            context.setParentClassLoader(Thread.currentThread().getContextClassLoader());
            ((StandardContext) context).setDelegate(true);
        }

        tomcat.start();
        System.out.format("Browse to http://localhost:%d using a 'private' window in your browser\n" +
                "Hit enter to stop tomcat:", port);
        new Scanner(System.in).nextLine();
        tomcat.stop();
    }

}
