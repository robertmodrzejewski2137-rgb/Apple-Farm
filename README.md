# Apple Farm Addon (Meteor Client, Minecraft 1.21.4)

Modul `apple-farmer` (kategoria World): sadzi sadzonki debu, uzywa bone meala,
niszczy liscie i pnie. Ludzkie opoznienia, plynny obrot glowy, losowe przerwy.

## Jak dostac jara BEZ instalowania czegokolwiek (GitHub Actions)
1. Zaloz konto na github.com, nowe repo (np. apple-farm), wgraj do niego CALA zawartosc tego folderu
   (razem z ukrytym folderem .github).
2. Wejdz w zakladke Actions -> workflow "Build mod" odpali sie sam (albo "Run workflow").
3. Po ok. 3-5 min wejdz w ukonczony run -> sekcja Artifacts -> pobierz `apple-farm-addon` (zip z jarem).
4. Jar wrzuc do .minecraft/mods obok Fabric Loadera, Fabric API (jesli wymagane) i Meteor Client 1.21.4.

## Lokalnie
JDK 21, potem `gradlew build` (Windows) lub `./gradlew build`. Jar: build/libs/.

## Uzycie
Hotbar: sadzonki debu, bone meal, motyka (Fortune III), opcjonalnie siekiera.
Stan na ziemi/trawie, wlacz modul. Do zbierania dropow wlacz ItemMagnet lub zrob leje.
Ustawienia ludzkosci: zakladka Human.
