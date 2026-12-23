#!/bin/bash
# Plays with the whole plugin on a small imitation of a server: every ability, roll, menu and command, the skill bar, the pictures
# of light, the first words of every power, and the upgrade of old config.yml files. The parts run side by side.
# run.sh <folder with the plugin's classes> <the libraries, with : between them> <a folder to work in>
cd "$(dirname "$0")/.." || exit 1
CLASSES=$1; LIBS=$2; OUT=$3; J="${JAVA_HOME:+$JAVA_HOME/bin/}"; RES=src/main/resources
[ -d "$CLASSES" ] && [ -n "$OUT" ] || { echo "run.sh <classes> <libraries> <work folder>"; exit 1; }
rm -rf "$OUT"; mkdir -p "$OUT/server/META-INF/services" "$OUT/tests" "$OUT/home"
echo com.mythicpowers.test.FakeRegistries > "$OUT/server/META-INF/services/io.papermc.paper.registry.RegistryAccess"
# what belongs to the server, and the tests (which are loaded like a plugin, together with it: see Boot)
SERVER="Boot Fake FakeRegistries Stack ChannelInitializeListenerHolder ClientboundSetPassengersPacket"
"${J}javac" --release 21 -nowarn -proc:none -d "$OUT/server" -cp "$LIBS" $(printf 'tests/%s.java ' $SERVER) 2>&1 | grep -v '^Note:'
"${J}javac" --release 21 -nowarn -proc:none -d "$OUT/tests" -cp "$OUT/server:$CLASSES:$LIBS" $(ls tests/*.java | grep -vE "/($(echo $SERVER | tr ' ' '|'))\.java") 2>&1 | grep -v '^Note:'
part() { # <name> <test> <its arguments>
    local name=$1 test=$2; shift 2; mkdir "$OUT/home/$name"
    ( ulimit -t 300; "${J}java" -Xmx500m -cp "$OUT/server:$LIBS" com.mythicpowers.boot.Boot "$CLASSES:$OUT/tests:$RES" "com.mythicpowers.$test" "$OUT/home/$name" $RES "$@" ) > "$OUT/$name.txt" 2>&1
    echo $? > "$OUT/$name.end"
}
part words chat.FirstWordsTest tests/config-*.yml &
part bar hud.HudTest &
part light fx.LightTest &
for p in abilities choices looks places trouble rolls menus commands; do part $p test.PlayTest $p & done
for n in 1 2; do part chaos$n test.ChaosTest $n 2500 & done
wait
bad=0
for p in words bar light abilities choices looks places trouble rolls menus commands chaos1 chaos2; do cat "$OUT/$p.txt"; [ "$(cat "$OUT/$p.end")" = 0 ] || bad=1; done
[ $bad = 0 ] && echo "All tests passed." || { echo "Some tests failed."; exit 1; }
