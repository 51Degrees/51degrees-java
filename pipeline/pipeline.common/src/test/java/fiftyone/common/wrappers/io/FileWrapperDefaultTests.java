/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2027 51 Degrees Mobile Experts Limited, Davidson House,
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

package fiftyone.common.wrappers.io;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Checking that a file can be read leaves it closed, and fails for a file
 * that is not there.
 */
public class FileWrapperDefaultTests {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void CheckReadable_File_CanBeDeletedAfter() throws IOException {
        File file = folder.newFile();
        new FileWrapperDefault(file.getPath()).checkReadable();
        // Windows does not delete a file that is still open or mapped.
        assertTrue(file.delete());
    }

    @Test
    public void CheckReadable_MissingFile_Throws() {
        String path = new File(folder.getRoot(), "none.dat").getPath();
        assertThrows(IOException.class,
            () -> new FileWrapperDefault(path).checkReadable());
    }
}
