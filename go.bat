@echo off
cls
call gradlew.bat run --args="C:\project\hec-java-dependency\input.csv c:\tmp\monolith-study.csv" --info 

:: call gradlew.bat run --args="C:\project\hec-java-dependency\input.csv c:\tmp\monolith-study.csv" --info --debug-jvm
