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

package fiftyone.pipeline.cloudrequestengine.flowelements;

/** Default settings of the Cloud Request Engine. */
public class Constants {
    /** Create a new instance. */
    public Constants() {
    }

	/** The default cloud service endpoint. */
	public static final String END_POINT_DEFAULT =
		"https://cloud.51degrees.com/api/v4";
	/** Environment variable that sets the cloud service endpoint. */
	public static final String CLOUD_ENDPOINT_VARIABLE = "_51DEGREES_CLOUD_ENDPOINT";
	/**
	 * The deprecated name of {@link #CLOUD_ENDPOINT_VARIABLE}, read when that
	 * variable is unset or empty, with a warning.
	 * @deprecated set {@link #CLOUD_ENDPOINT_VARIABLE} instead
	 */
	@Deprecated
	public static final String FOD_CLOUD_API_URL = "FOD_CLOUD_API_URL";
	/**
	 * Default timeout of each request to the cloud service, in milliseconds, as
	 * the Configuration options table of the specification gives.
	 */
	public static final int DEFAULT_TIMEOUT_MILLIS = 2000;
	/**
	 * Default recovery period in seconds, as RecoverySeconds in the
	 * Configuration options table of the specification gives.
	 */
	public static final double DEFAULT_RECOVERY_SECONDS = 60.0;
	/**
	 * Default number of requests that must fail discovery within the failures
	 * window to start the recovery period, as FailuresToEnterRecovery in the
	 * Configuration options table of the specification gives.
	 */
	public static final int DEFAULT_FAILURES_TO_ENTER_RECOVERY = 10;
	/**
	 * Default failures window in seconds, as FailuresWindowSeconds in the
	 * Configuration options table of the specification gives.
	 */
	public static final int DEFAULT_FAILURES_WINDOW_SECONDS = 100;
	
}
