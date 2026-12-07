package de.seuhd.codeslop

/**
 * The settings of JFR for `testReads` (ADR 018): each loaded class, read file, and started process, without the
 * threshold and the throttle of 100 reads per second of the default settings.
 */
const val RECORDING_SETTINGS = """<?xml version="1.0" encoding="UTF-8"?>
<configuration version="2.0" label="Reads of a test class">
  <event name="jdk.ClassLoad">
    <setting name="enabled">true</setting>
    <setting name="stackTrace">false</setting>
    <setting name="threshold">0 ms</setting>
  </event>
  <event name="jdk.FileRead">
    <setting name="enabled">true</setting>
    <setting name="stackTrace">false</setting>
    <setting name="threshold">0 ms</setting>
    <setting name="throttle">off</setting>
  </event>
  <event name="jdk.ProcessStart">
    <setting name="enabled">true</setting>
    <setting name="stackTrace">false</setting>
    <setting name="threshold">0 ms</setting>
  </event>
</configuration>
"""
