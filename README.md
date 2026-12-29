# C++ Tab Groups for Rider

Shows `Foo.h` and `Foo.cpp` as one editor tab with a button for each file.
A dimmed button means that file exists but is not open; click it to open it.
Closing the tab closes all its files. Ctrl+O switches between them.
Choose which extensions share a tab in **Settings > Tools > Tab Groups**, one group per line. The default is `h, cpp`.
Turn it off with **Tools > Group Related Tabs**.

Each file keeps its own platform tab, and the inactive one is hidden. `TabGroupService` holds all the code
that depends on platform internals, so look there first when a Rider update breaks something.

## Example
Go from this:
<img width="1061" height="85" alt="image" src="https://github.com/user-attachments/assets/22e94029-b68c-4674-9ac4-62bbb22eedc5" />

To this:
<img width="1062" height="43" alt="image" src="https://github.com/user-attachments/assets/b244dd4f-4c98-4d8a-b1bc-52a120ee1de2" />

By default, it groups header and source files for C++, but extension groupings can be edited in the settings for Tab Groups:
<img width="884" height="692" alt="image" src="https://github.com/user-attachments/assets/7f9ab1f6-ac33-4d5a-8cfe-179918486e48" />



## Install

Requires Rider 2026.3. Other versions are not supported, because the plugin relies on Rider internals.

1. Download the plugin zip from [Releases](https://github.com/kevinrmahoney/RiderTabGroups/releases).
   If there is none for your version, build it as described below. Do not unpack the zip.
2. In Rider, open **Settings > Plugins**, click the gear icon and choose **Install Plugin from Disk**.
3. Select the zip and restart Rider.

## Build

Set `riderPath` in `gradle.properties` to your Rider folder first.

Gradle needs Java 25. Rider's own runtime works:

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\JetBrains Rider 2026.3.2\jbr"
.\gradlew.bat test          # tests
.\gradlew.bat verifyPlugin  # compatibility with the installed Rider
.\gradlew.bat runRider      # separate Rider with the plugin
.\gradlew.bat buildPlugin   # zip in build\distributions
```

## License

[MIT](LICENSE)

## Support
Contact me at kevinraymahoney@gmail.com
Feel free to submit PRs or throw me suggestions

## Like it? Buy me a coffee!
Consider throwing me a dollar: https://www.buymeacoffee.com/kevinraymai
