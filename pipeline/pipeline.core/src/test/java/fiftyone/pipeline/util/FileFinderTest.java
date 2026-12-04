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

import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static fiftyone.pipeline.util.FileFinder.*;

public class FileFinderTest {
    Logger logger = LoggerFactory.getLogger(FileFinder.class);
    static final String TEST_FILE = "filefinder-test.xml";

    /**
     * non existent
     **/
    @Test(expected = Exception.class)
    public void testGetFilePathNonExist() {
        getFilePath("xyzw");
    }

    /**
     * exists
     **/
    @Test()
    public void testGetFilePathExist() {
        File f = getFilePath(TEST_FILE);
        logger.info(f.getAbsolutePath());
        Assert.assertTrue(TEST_FILE.endsWith(f.getName()));
    }

    /**
     * The search is below the folder the system property
     * _51DEGREES_PROJECT_ROOT names, so a file that is only there is found.
     **/
    @Test()
    public void testGetFilePathBelowProjectRoot() throws Exception {
        String name = "_51DEGREES_PROJECT_ROOT";
        String before = System.getProperty(name);
        Path root = Files.createTempDirectory("filefinder-root");
        Path file = Files.createTempFile(root, "filefinder-root", ".xml");
        try {
            System.setProperty(name, root.toString());
            File found = getFilePath(file.getFileName().toString());
            Assert.assertEquals(file.toFile().getCanonicalFile(),
                found.getCanonicalFile());
        } finally {
            if (before == null) {
                System.clearProperty(name);
            } else {
                System.setProperty(name, before);
            }
            Files.delete(file);
            Files.delete(root);
        }
    }

    /**
     * Where _51DEGREES_PROJECT_ROOT is set neither as an environment variable
     * nor as a system property, the deprecated system property project.root
     * still names the folder the search is below.
     **/
    @Test()
    public void testGetFilePathBelowDeprecatedProjectRoot() throws Exception {
        String name = "_51DEGREES_PROJECT_ROOT";
        String deprecated = "project.root";
        Assume.assumeTrue(System.getenv(name) == null);
        String before = System.getProperty(name);
        String deprecatedBefore = System.getProperty(deprecated);
        Path root = Files.createTempDirectory("filefinder-old-root");
        Path file = Files.createTempFile(root, "filefinder-old-root", ".xml");
        try {
            System.clearProperty(name);
            System.setProperty(deprecated, root.toString());
            File found = getFilePath(file.getFileName().toString());
            Assert.assertEquals(file.toFile().getCanonicalFile(),
                found.getCanonicalFile());
        } finally {
            if (before == null) {
                System.clearProperty(name);
            } else {
                System.setProperty(name, before);
            }
            if (deprecatedBefore == null) {
                System.clearProperty(deprecated);
            } else {
                System.setProperty(deprecated, deprecatedBefore);
            }
            Files.delete(file);
            Files.delete(root);
        }
    }

}