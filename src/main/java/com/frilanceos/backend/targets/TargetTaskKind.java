package com.frilanceos.backend.targets;

/**
 * What kind of work a task is. A closed enum rather than free text so the board
 * can filter and later reports can count by kind.
 */
public enum TargetTaskKind {
    CREATIVE,
    LAUNCH,
    OPTIMIZATION,
    REPORT,
    OTHER
}
