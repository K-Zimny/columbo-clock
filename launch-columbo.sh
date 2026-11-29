#!/bin/bash
cd -- "$(dirname -- "$0")" || exit 1
exec /usr/bin/java -cp 'lib/*' javaTime.java
