# Build helper: NeoForm runtime cannot reach Mojang directly on this machine, so route Java through the local proxy.
$env:JAVA_TOOL_OPTIONS = "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=7897 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=7897 -Dhttp.nonProxyHosts=localhost|127.*"
& "$PSScriptRoot\gradlew.bat" @args --console=plain
