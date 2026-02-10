@echo off
setlocal enabledelayedexpansion

set REPORT_CSV=c:\tmp\monolith-study.csv
if exist %REPORT_CSV% del %REPORT_CSV%

:DssVue
call :find_jar "C:\bin\HEC-DSSVue-4.0.9\jar" "hec-monolith-*.jar" REF_JAR
call gradlew.bat run --args="--column dssvue --output-file=%REPORT_CSV% --reference-jar !REF_JAR! --filter hec-monolith --classpath C:\bin\HEC-DSSVue-4.0.9\jar\*;C:\bin\HEC-DSSVue-4.0.9\jar\ext\* C:\bin\HEC-DSSVue-4.0.9\jar\dssgui-4.0.9.jar C:\bin\HEC-DSSVue-4.0.9\jar\ext\*.jar"

:MetVue

set MV_MODULES=C:\bin\HEC-MetVue-3.4.1\metvue\modules
set MV_JAR=%MV_MODULES%\ext\mil.army.usace.hec.metvue.MetVueJars
set MV_GUI=%MV_MODULES%\mil-army-usace-hec-metvue-MetVueGui.jar

set MV_CP="%MV_JAR%\mil-army-usace-hec\*;%MV_JAR%\mil-army-usace-hec-map\hec-osmmap.jar;%MV_JAR%\mil-army-usace-hec-nf-framework\nf-framework-core.jar;%MV_JAR%\com-rma-paint\*;%MV_GUI%;%MV_MODULES%\*"

echo MetVue Classpath: %MV_CP%
call gradlew.bat run --args="--column metvue --output-file=%REPORT_CSV% --reference-jar %MV_JAR%\mil-army-usace-hec\hec-monolith.jar --filter hec-monolith --classpath %MV_CP%  %MV_GUI% %MV_MODULES%\*"

:RTS
:: C:\bin\HEC-RTS-3.6.0.35-Alpha\shared\jar
SET VER=3.6.0.35-Alpha
set CWMS=C:\bin\HEC-RTS-%VER%
set CWMS_SHARED=%CWMS%\shared\jar

call :create_classpath "%CWMS_SHARED%" "*.jar" RTS_JAR
call :create_classpath "%CWMS_SHARED%\ext" "*.jar" RTS_EXT
call :create_classpath "%CWMS_SHARED%\sys" "*.jar" RTS_SYS
call :create_classpath "%CWMS%\HEC-RTS\jar\ext" "*.jar" CAVI

echo CAVI Classpath: !CAVI!
set HMS=%CWMS%\HEC-HMS\lib\hms-command-1.1.jar

set RTS_CP=!RTS_JAR!;!RTS_EXT!;!RTS_SYS!;!CAVI!;!HMS!

::call :find_jar %CWMS_SHARED% "hec-monolith-7*.jar" REF_JAR
set REF_JAR=%CWMS_SHARED%\hec-monolith-7.0.4.jar
call :find_jar %CWMS_SHARED% "*.jar" RTS_JARS

pause
call gradlew.bat run --args="--column rts-app --output-file=%REPORT_CSV% --reference-jar !REF_JAR! --filter hec-monolith --classpath %RTS_CP% %CWMS_SHARED%\RTS-Application-%VER%.jar %REF_JAR%"



:FIA

set FIA_JAR=C:\project\hec-fia\FIA-Install\build\installer\jar
call :find_jar %FIA_JAR%\system "hec-monolith-*.jar" REF_JAR
call :find_jar %FIA_JAR%\ "fia-nf-*.jar" FIA_APP

call gradlew.bat run --args="--column fia --output-file=%REPORT_CSV% --reference-jar !REF_JAR! --filter hec-monolith --classpath %FIA_JAR%\*;%FIA_JAR%\system\*  %FIA_APP%"


:ResSim
set RESSIM_JAR="C:\bin\HEC-ResSim-4.0\jar"
call :create_classpath %RESSIM_JAR% "hec-*.jar" HEC
call :create_classpath %RESSIM_JAR% "dss*.jar" DSS
call :create_classpath %RESSIM_JAR% "cwms*.jar" CWMS
call :create_classpath %RESSIM_JAR% "ResSim*.jar" RSS
set CP=!HEC!;!DSS!;!CWMS!;!RSS!


call :find_jar %RESSIM_JAR% "hec-monolith-*.jar" REF_JAR
call gradlew.bat run --args="--column ressim --output-file=%REPORT_CSV% --reference-jar !REF_JAR! --filter hec-monolith --classpath %CP%  %RESSIM_JAR%\ResSimApp-4.0.1.jar"


:: OpenDCS
set DCS_DIR="C:\bin\opendcs-7.0.16"
call :find_jar "%DCS_DIR%\dep" "hec-monolith-*.jar" REF_JAR
call gradlew.bat run --args="--column opendcs --output-file=%REPORT_CSV% --reference-jar !REF_JAR! --filter hec-monolith --classpath %DCS_DIR%\bin\opendcs.jar;%DCS_DIR%\dep\* %DCS_DIR%\bin\*.jar" 


:: HMS
call :find_jar "C:\bin\HEC-HMS-4.13\lib" "hec-monolith-*.jar" REF_JAR
call gradlew.bat run --args="--column hms --output-file=%REPORT_CSV% --reference-jar !REF_JAR! --filter hec-monolith --classpath C:\bin\HEC-HMS-4.13\lib\*;C:\bin\HEC-HMS-4.13\hms.jar C:\bin\HEC-HMS-4.13\hms.jar"


:: SSP
call :create_classpath "c:\bin\HEC-SSP-2.3.1-beta.1\lib" "hec-*.jar" CP
set CP=C:\bin\HEC-SSP-2.3.1-beta.1\lib\ssp.jar;!CP!

call :find_jar "C:\bin\HEC-SSP-2.3.1-beta.1\lib" "hec-monolith-*.jar" REF_JAR
call gradlew.bat run --args="--column ssp --output-file=%REPORT_CSV% --reference-jar !REF_JAR! --filter hec-monolith --classpath %CP% C:\bin\HEC-SSP-2.3.1-beta.1\lib\ssp.jar"




goto :eof

:find_jar
:: %1 is the directory to search
:: %2 is the pattern (e.g. "hec-monolith-*.jar")
:: %3 is the name of the variable to store the result
set "FJ_DIR=%~1"
set "FJ_PATTERN=%~2"
set "FJ_RETURN=%~3"
set "%FJ_RETURN%="
for %%f in ("%FJ_DIR%\%FJ_PATTERN%") do set "%FJ_RETURN%=%%f"
goto :eof

:create_classpath
:: %1 is the first argument (directory)
:: %2 is the second argument (filter)
:: %3 is the third argument (the name of the variable to store the output)

set "CP_DIR=%~1"
set "FILTER=%~2"
set "RETURN_VAR=%~3"

set "CP="

:: Loop through all files matching the filter and append them
for %%f in ("%CP_DIR%\%FILTER%") do (
    set "CP=!CP!;%%f"
)

:: Set the return variable (using the name passed in %3) to the final classpath value
set "%RETURN_VAR%=!CP!"

:: Return from the subroutine
goto :eof