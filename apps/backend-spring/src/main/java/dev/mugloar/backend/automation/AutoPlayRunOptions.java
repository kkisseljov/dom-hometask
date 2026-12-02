package dev.mugloar.backend.automation;

import dev.mugloar.backend.automation.profile.AutoPlayProfile;

import java.time.Duration;

/**
 * Profile and pacing settings for one automated run.
 */
record AutoPlayRunOptions(AutoPlayProfile profile, Duration delay, AutoPlayPause pause) {
}
