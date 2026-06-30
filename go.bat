@echo off
cls
set PROJECT_HOME=C:\project\hec-java-dependency
call gradlew.bat run --args="%PROJECT_HOME%\input.csv %PROJECT_HOME%\study-results\monolith-study.csv" --info 
    
:: call gradlew.bat run --args="%PROJECT_HOME%\input.csv %PROJECT_HOME%\study-results\monolith-study.csv" --info --debug-jvm
