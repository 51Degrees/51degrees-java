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

package fiftyone.pipeline.util;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static java.util.Objects.isNull;

/** Finds files by searching the folders below a root. */
public class FileFinder {
    /** Create a new instance. */
    public FileFinder() {
    }

    /**
     * MAX depth to iterate when searching for files below specified root
     */
    public static int DEPTH_TO_SEARCH = 30;

    /**
     * The environment variable, or the system property where that is not
     * set, that names the folder {@link #getFilePath(String)} searches below.
     */
    public static final String PROJECT_ROOT_NAME = "_51DEGREES_PROJECT_ROOT";

    /**
     * A deprecated system property that names the same folder. It is read
     * only where {@value #PROJECT_ROOT_NAME} is not set, with a warning.
     */
    private static final String DEPRECATED_PROJECT_ROOT_NAME = "project.root";

    private static final AtomicBoolean deprecatedNameWarned =
        new AtomicBoolean(false);

    private static final Logger logger =
        LoggerFactory.getLogger(FileFinder.class);

    /**
     * Search for a resource (file) in a context {searchRoot}
     *
     * The file sought must end in the supplied string, where the components of the string
     * must wholly match the components of the location it is found in - per {@link Path#endsWith}
     *
     * When using this feature be aware that the first match is returned, not the closest in scope,
     * so try to use unique paths.
     *
     * @param file       the qualified name of the resource to find
     * @param searchRoot which part of the directory structure to search
     * @return a File representing the resource
     * @throws IllegalArgumentException if the resource can't be found
     */
    public static File getFilePath(String file, String searchRoot) {
        try {
            Optional<Path> p = Files.find(
                            Paths.get(searchRoot),
                            DEPTH_TO_SEARCH,
                            (path, a) -> path.endsWith(file))
                    .findFirst();
            if (p.isPresent()) {
                return p.get().toFile();
            }
        } catch (IOException e) {
            // drop through
        }
        throw new IllegalArgumentException("Cannot find " + file + " in " + searchRoot);
    }

    /**
     * Search (the project directory) for a resource. If it doesn't exist throw an exception.
     *
     * If the environment variable {@value #PROJECT_ROOT_NAME} has been set,
     * or the system property of the same name, probably in the maven surefire
     * plugin config, then this is set as the scope of the search. Otherwise
     * the deprecated system property project.root is read, with a warning,
     * and where that is not set either the scope is system property user.dir
     * (the directory Java was launched from).
     *
     * @param file the qualified name of the resource to find
     * @return a File representing the resource
     * @see #getFilePath(String, String)
     */
    public static File getFilePath(String file) {
        String searchRoot = System.getenv(PROJECT_ROOT_NAME);
        if (isNull(searchRoot) || searchRoot.trim().isEmpty()) {
            searchRoot = System.getProperty(PROJECT_ROOT_NAME);
        }
        if (isNull(searchRoot) || searchRoot.trim().isEmpty()) {
            searchRoot = System.getProperty(DEPRECATED_PROJECT_ROOT_NAME);
            if (isNull(searchRoot) == false &&
                searchRoot.trim().isEmpty() == false &&
                deprecatedNameWarned.compareAndSet(false, true)) {
                logger.warn("The system property '" +
                    DEPRECATED_PROJECT_ROOT_NAME + "' is deprecated. Set '" +
                    PROJECT_ROOT_NAME + "' instead.");
            }
        }
        if (isNull(searchRoot) || searchRoot.trim().isEmpty()) {
            searchRoot = System.getProperty("user.dir");
        }
        return getFilePath(file, searchRoot);
    }
}
