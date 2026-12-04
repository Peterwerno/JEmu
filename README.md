# JEmu
This project is a Java-based emulator for various retro computer systems from Z80 and 6502 processor-based models such as the Sinclair or Commodore computers to some very special items such as 1980s digital watches, etc.

## Building and running

The project is built with Maven and targets Java 26.

```
mvn package                 # compile and build target/jemu-0.2.0-SNAPSHOT.jar
mvn exec:java               # start the Seiko UC-2000 debugger GUI
```

In NetBeans (or any other IDE with Maven support) simply open the folder
containing `pom.xml` as a project; *Run Project* starts `org.jemu.micro.DebuggerGUI`.

The original NetBeans 8 / Ant project files were removed in favour of the Maven build;
they are still available in the Git history.
