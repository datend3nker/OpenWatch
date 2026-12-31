# Changelog

## 0.12.1 - 2026-12-26

### English

- **Amazfit Helio Strap (#188):** it is now treated as a heart rate sensor, added under Other devices, and no longer listed under Pair a watch, where it gave no heart rate. If you added one as a watch, remove it and add it again. It is found only while it broadcasts its heart rate. Not yet tried on a Helio Strap.
- **Fixes:** no Amazfit is taken for a Wear OS watch by its name any more.

### Espanol

- **Amazfit Helio Strap (#188):** ahora se trata como un sensor de frecuencia cardiaca, se anade en Otros dispositivos y ya no aparece en Emparejar un reloj, donde no daba ninguna frecuencia cardiaca. Si anadiste una como reloj, quitala y anadela de nuevo. Solo se encuentra mientras emite su frecuencia cardiaca. Aun sin probar en una Helio Strap.
- **Correcciones:** ningun Amazfit se toma ya por un reloj Wear OS por su nombre.

### Deutsch

- **Amazfit Helio Strap (#188):** er gilt jetzt als Herzfrequenzsensor, wird unter Weitere Geraete hinzugefuegt und steht nicht mehr unter Uhr koppeln, wo er keine Herzfrequenz lieferte. Hast du einen als Uhr hinzugefuegt, entferne ihn und fuege ihn neu hinzu. Er wird nur gefunden, solange er seine Herzfrequenz sendet. Noch nicht an einem Helio Strap erprobt.
- **Korrekturen:** kein Amazfit wird mehr wegen seines Namens fuer eine Wear-OS-Uhr gehalten.

### Italiano

- **Amazfit Helio Strap (#188):** ora e trattata come un sensore di frequenza cardiaca, si aggiunge in Altri dispositivi e non compare piu in Associa un orologio, dove non dava alcuna frequenza cardiaca. Se ne hai aggiunta una come orologio, rimuovila e aggiungila di nuovo. Si trova solo mentre trasmette la frequenza cardiaca. Non ancora provato su una Helio Strap.
- **Correzioni:** nessun Amazfit viene piu preso per un orologio Wear OS a causa del nome.

### Eesti

- **Amazfit Helio Strap (#188):** seda kasitletakse nuud pulsiandurina, see lisatakse jaotises Muud seadmed ja seda ei pakuta enam kellana, kus see pulssi ei andnud. Kui lisasid selle kellana, eemalda see ja lisa uuesti. See leitakse ainult siis, kui see oma pulssi edastab. Helio Strapil veel proovimata.
- **Parandused:** uhtegi Amazfiti ei peeta enam nime jargi Wear OS-i kellaks.

### Portugues

- **Amazfit Helio Strap (#188):** passa a ser tratada como um sensor de frequencia cardiaca, adiciona-se em Outros dispositivos e ja nao aparece em Emparelhar um relogio, onde nao dava nenhuma frequencia cardiaca. Se adicionou uma como relogio, remova-a e adicione-a de novo. So e encontrada enquanto transmite a frequencia cardiaca. Ainda nao experimentado numa Helio Strap.
- **Correcoes:** nenhum Amazfit e tomado por um relogio Wear OS por causa do nome.

## 0.12.0 - 2026-12-25

### English

- **Bike sensors and foot pods:** a bike's speed, cadence and power sensors and a running foot pod are added like a heart rate strap and stream into a workout OpenVitals 2.24.0 records. If you had sensors in OpenVitals, add them again here.
- **Huawei blood pressure (#181):** a WATCH D2's readings are written to Health Connect at a sync, those of a 24-hour measurement too. A WATCH D3 has not been tried.
- **Huawei satellite data for GPS (experimental):** a watch that asks for it gets fresh satellite data from OpenBridge 0.3.0, so it finds a position in seconds. Off by default; tried on a Watch GT 4.
- **Huawei, sent from the phone:** a route to follow, songs, a picture for the photo face, your own quick replies and the icons of the apps beside their notifications.
- **Huawei, read from the watch:** ECGs, shared with the apps you connect, and the band's own checks of your pulse's rhythm. The ECGs have not been tried on a watch yet.
- **Phone workouts on the band** is now a switch on the band's screen, off by default. Turn it on if it worked on your band.
- **Korean:** the phone app and the watch app are translated.
- **Garmin with Wi-Fi (#144):** a watch with a saved Wi-Fi network uploads a workout to Garmin itself and then offers it to no phone app. Remove the watch's saved networks, and the next ones come with a sync.
- **Colours:** the phone app shows its own colours instead of the wallpaper's, and the sleep stages can be seen on the watch.
- **Fixes:** a calibrated Huawei band keeps measuring stress; a band that refuses one connection is no longer lost; a workout already written is not read again at every sync, and one without its details is still written; pool swims, hikes and older bands' routes come complete; the GT 2 says what a reminder is about; splits leave out what was covered during a pause.

### Espanol

- **Sensores de bici y de pie:** los sensores de velocidad, cadencia y potencia de una bici y un sensor de pie para correr se anaden como una banda de frecuencia cardiaca y transmiten a un entrenamiento que graba OpenVitals 2.24.0. Si tenias sensores en OpenVitals, anadelos aqui de nuevo.
- **Presion arterial de Huawei (#181):** las lecturas de un WATCH D2 se escriben en Health Connect al sincronizar, tambien las de una medicion de 24 horas. Un WATCH D3 no se ha probado.
- **Datos de satelites para el GPS de Huawei (experimental):** un reloj que los pide recibe datos recientes de OpenBridge 0.3.0 y encuentra su posicion en segundos. Desactivado por defecto; probado en un Watch GT 4.
- **Huawei, enviado desde el telefono:** una ruta para seguir, canciones, una imagen para la esfera de foto, tus propias respuestas rapidas y los iconos de las aplicaciones junto a sus notificaciones.
- **Huawei, leido del reloj:** los ECG, compartidos con las aplicaciones que conectas, y las comprobaciones del ritmo del pulso que hace la propia pulsera. Los ECG aun no se han probado en un reloj.
- **Entrenamientos del telefono en la pulsera** es ahora un interruptor en la pantalla de la pulsera, desactivado por defecto. Activalo si funcionaba en la tuya.
- **Coreano:** la aplicacion del telefono y la del reloj estan traducidas.
- **Garmin con Wi-Fi (#144):** un reloj con una red Wi-Fi guardada sube el entrenamiento a Garmin por su cuenta y despues no lo ofrece a ninguna aplicacion del telefono. Quita las redes guardadas del reloj y los siguientes llegaran al sincronizar.
- **Colores:** la aplicacion del telefono muestra sus propios colores en lugar de los del fondo de pantalla, y las fases del sueno se distinguen en el reloj.
- **Correcciones:** una pulsera Huawei calibrada sigue midiendo el estres; una pulsera que rechaza una conexion ya no se pierde; un entrenamiento ya escrito no se vuelve a leer en cada sincronizacion, y uno sin detalles se escribe igualmente; la natacion en piscina, el senderismo y las rutas de pulseras antiguas llegan completos; el GT 2 dice de que trata un recordatorio; los parciales dejan fuera lo recorrido durante una pausa.

### Deutsch

- **Radsensoren und Laufsensoren:** Geschwindigkeits-, Trittfrequenz- und Leistungssensoren am Fahrrad und ein Laufsensor werden wie ein Brustgurt hinzugefuegt und uebertragen in ein Training, das OpenVitals 2.24.0 aufzeichnet. Hattest du Sensoren in OpenVitals, fuege sie hier neu hinzu.
- **Huawei: Blutdruck (#181):** die Messungen einer WATCH D2 kommen bei einer Synchronisierung in Health Connect, auch die einer 24-Stunden-Messung. Eine WATCH D3 ist nicht erprobt.
- **Huawei: Satellitendaten fuer GPS (experimentell):** eine Uhr, die danach fragt, bekommt frische Satellitendaten von OpenBridge 0.3.0 und findet ihre Position in Sekunden. Standardmaessig aus; auf einer Watch GT 4 erprobt.
- **Huawei, vom Telefon gesendet:** eine Route zum Folgen, Musik, ein Bild fuer das Foto-Zifferblatt, eigene Schnellantworten und die Symbole der Apps neben ihren Benachrichtigungen.
- **Huawei, von der Uhr gelesen:** EKGs, geteilt mit den Apps, die du verbindest, und die eigenen Pulsrhythmus-Pruefungen des Armbands. Die EKGs sind noch auf keiner Uhr erprobt.
- **Handy-Trainings auf dem Armband** ist jetzt ein Schalter auf der Seite des Armbands, standardmaessig aus. Schalte ihn ein, wenn es auf deinem Armband funktionierte.
- **Koreanisch:** die Telefon-App und die Uhren-App sind uebersetzt.
- **Garmin mit WLAN (#144):** eine Uhr mit gespeichertem WLAN laedt ein Training selbst zu Garmin hoch und bietet es danach keiner Telefon-App mehr an. Entferne die gespeicherten Netze der Uhr, dann kommen die naechsten mit einer Synchronisierung.
- **Farben:** die Telefon-App zeigt ihre eigenen Farben statt der des Hintergrundbilds, und die Schlafphasen sind auf der Uhr zu sehen.
- **Korrekturen:** ein kalibriertes Huawei-Armband misst weiter Stress; ein Armband, das eine Verbindung ablehnt, geht nicht mehr verloren; ein schon geschriebenes Training wird nicht bei jeder Synchronisierung neu gelesen, und eines ohne Details wird trotzdem geschrieben; Schwimmen im Becken, Wanderungen und Routen aelterer Armbaender kommen vollstaendig an; die GT 2 sagt, worum es in einer Erinnerung geht; Abschnitte lassen weg, was waehrend einer Pause zurueckgelegt wurde.

### Italiano

- **Sensori per bici e foot pod:** i sensori di velocita, cadenza e potenza di una bici e un foot pod per la corsa si aggiungono come una fascia cardio e trasmettono a un allenamento registrato da OpenVitals 2.24.0. Se avevi sensori in OpenVitals, aggiungili di nuovo qui.
- **Pressione sanguigna Huawei (#181):** le misurazioni di un WATCH D2 vengono scritte in Health Connect alla sincronizzazione, anche quelle di una misurazione di 24 ore. Un WATCH D3 non e stato provato.
- **Dati satellitari per il GPS Huawei (sperimentale):** un orologio che li chiede riceve dati recenti da OpenBridge 0.3.0 e trova la posizione in pochi secondi. Disattivato per impostazione predefinita; provato su un Watch GT 4.
- **Huawei, inviato dal telefono:** un percorso da seguire, canzoni, un'immagine per il quadrante con foto, le tue risposte rapide e le icone delle app accanto alle loro notifiche.
- **Huawei, letto dall'orologio:** gli ECG, condivisi con le app che colleghi, e i controlli del ritmo del polso fatti dal braccialetto stesso. Gli ECG non sono ancora stati provati su un orologio.
- **Allenamenti del telefono sul braccialetto** e ora un interruttore nella schermata del braccialetto, disattivato per impostazione predefinita. Attivalo se sul tuo funzionava.
- **Coreano:** l'app del telefono e quella dell'orologio sono tradotte.
- **Garmin con Wi-Fi (#144):** un orologio con una rete Wi-Fi salvata carica l'allenamento su Garmin da solo e poi non lo offre a nessuna app del telefono. Rimuovi le reti salvate dell'orologio e i prossimi arriveranno con una sincronizzazione.
- **Colori:** l'app del telefono mostra i propri colori invece di quelli dello sfondo, e le fasi del sonno si vedono sull'orologio.
- **Correzioni:** un braccialetto Huawei calibrato continua a misurare lo stress; un braccialetto che rifiuta una connessione non va piu perso; un allenamento gia scritto non viene riletto a ogni sincronizzazione, e uno senza dettagli viene scritto lo stesso; nuoto in piscina, escursioni e percorsi dei braccialetti piu vecchi arrivano completi; il GT 2 dice di che cosa tratta un promemoria; le frazioni lasciano fuori cio che si e percorso durante una pausa.

### Eesti

- **Rattaandurid ja jalaandurid:** ratta kiiruse-, kadentsi- ja voimsusandurid ning jooksu jalaandur lisatakse nagu pulsivoo ja need edastavad naite treeningusse, mida OpenVitals 2.24.0 salvestab. Kui sul olid andurid OpenVitalsis, lisa need siin uuesti.
- **Huawei vererohk (#181):** WATCH D2 naidud kirjutatakse sunkroonimisel Health Connecti, ka 24 tunni mootmise omad. WATCH D3 ei ole proovitud.
- **Huawei satelliidiandmed GPS-ile (katseline):** kell, mis neid kusib, saab varsked andmed OpenBridge 0.3.0-lt ja leiab asukoha sekunditega. Vaikimisi valjas; proovitud Watch GT 4-l.
- **Huawei, telefonist saadetud:** marsruut jargimiseks, laulud, pilt fotoga sihverplaadile, sinu enda kiirvastused ja rakenduste ikoonid nende teavituste korval.
- **Huawei, kellast loetud:** EKG-d, mida jagatakse uhendatud rakendustega, ja vooru enda pulsirutmi kontrollid. EKG-sid ei ole veel uhelgi kellal proovitud.
- **Telefoni treeningud kaevorul** on nuud luliti kaevoru ekraanil, vaikimisi valjas. Luliti sisse, kui see sinu vorul tootas.
- **Korea keel:** telefoni ja kella rakendus on tolgitud.
- **Garmin WiFi-ga (#144):** kell, millel on salvestatud WiFi-vork, laadib treeningu ise Garmini ja ei paku seda parast enam uhelegi telefoni rakendusele. Eemalda kella salvestatud vorgud, ja jargmised tulevad sunkroonimisega.
- **Varvid:** telefoni rakendus naitab oma varve, mitte taustapildi omi, ja unefaasid on kellal naha.
- **Parandused:** kalibreeritud Huawei voru moodab stressi edasi; voru, mis keeldub uhest uhendusest, ei lahe enam kaduma; juba kirjutatud treeningut ei loeta igal sunkroonimisel uuesti, ja uksikasjadeta treening kirjutatakse ikka; basseiniujumine, matkad ja vanemate vorude marsruudid tulevad taielikult; GT 2 utleb, mille kohta meeldetuletus on; loigud jatavad valja pausi ajal labitu.

### Portugues

- **Sensores de bicicleta e de pe:** os sensores de velocidade, cadencia e potencia de uma bicicleta e um sensor de pe para corrida adicionam-se como uma cinta de frequencia cardiaca e transmitem para um treino que o OpenVitals 2.24.0 grava. Se tinha sensores no OpenVitals, adicione-os aqui de novo.
- **Tensao arterial Huawei (#181):** as leituras de um WATCH D2 sao escritas no Health Connect ao sincronizar, tambem as de uma medicao de 24 horas. Um WATCH D3 nao foi experimentado.
- **Dados de satelite para o GPS Huawei (experimental):** um relogio que os pede recebe dados recentes do OpenBridge 0.3.0 e encontra a posicao em segundos. Desligado por predefinicao; experimentado num Watch GT 4.
- **Huawei, enviado do telemovel:** um percurso para seguir, musicas, uma imagem para o mostrador com foto, as suas respostas rapidas e os icones das apps ao lado das suas notificacoes.
- **Huawei, lido do relogio:** os ECG, partilhados com as apps que liga, e as verificacoes do ritmo do pulso feitas pela propria pulseira. Os ECG ainda nao foram experimentados num relogio.
- **Treinos do telemovel na pulseira** e agora um interruptor no ecra da pulseira, desligado por predefinicao. Ligue-o se funcionava na sua.
- **Coreano:** a app do telemovel e a do relogio estao traduzidas.
- **Garmin com Wi-Fi (#144):** um relogio com uma rede Wi-Fi guardada envia o treino para a Garmin sozinho e depois nao o oferece a nenhuma app do telemovel. Remova as redes guardadas do relogio e os proximos chegam com uma sincronizacao.
- **Cores:** a app do telemovel mostra as suas proprias cores em vez das do papel de parede, e as fases do sono veem-se no relogio.
- **Correcoes:** uma pulseira Huawei calibrada continua a medir o stress; uma pulseira que recusa uma ligacao ja nao se perde; um treino ja escrito nao e lido de novo em cada sincronizacao, e um sem detalhes e escrito na mesma; natacao em piscina, caminhadas e percursos de pulseiras mais antigas chegam completos; o GT 2 diz de que trata um lembrete; os parciais deixam de fora o que se percorreu durante uma pausa.

## 0.11.2 - 2026-12-21

### English

- **Garmin: missed workouts are looked for in the watch's whole file list (#144).** A Fenix 6X does not count a workout it recorded away from the phone as new, in either of Garmin's file protocols: 0.11.1 asked the newer one and found no workout there either. A sync now also reads every file the watch holds, once, and takes the workouts recorded since the watch was added that the phone does not have, whatever the watch's synced mark says. Not yet tried on a watch.
- **Garmin: Sync details** show the whole list by type, with how many files the watch marks as synced, and count the newer service's list by type instead of cutting it at sixty entries.
- **Fixes:** Sync details name what took the radio from a held connection instead of "another task".

### Espanol

- **Garmin: los entrenamientos que faltan se buscan en la lista completa de archivos del reloj (#144).** Un Fenix 6X no cuenta como nuevo un entrenamiento grabado lejos del telefono, en ninguno de los dos protocolos de archivos de Garmin: 0.11.1 pregunto al mas reciente y tampoco encontro alli ningun entrenamiento. Una sincronizacion lee ahora tambien, una vez, todos los archivos que tiene el reloj y toma los entrenamientos grabados desde que se anadio el reloj que el telefono no tiene, diga lo que diga la marca de sincronizado del reloj. Aun sin probar en un reloj.
- **Garmin: Detalles de sincronizacion** muestra la lista completa por tipo, con cuantos archivos marca el reloj como sincronizados, y cuenta por tipo la lista del servicio nuevo en lugar de cortarla en sesenta entradas.
- **Correcciones:** Detalles de sincronizacion nombra que quito la radio a una conexion mantenida en lugar de "another task".

### Deutsch

- **Garmin: fehlende Trainings werden in der ganzen Dateiliste der Uhr gesucht (#144).** Eine Fenix 6X zaehlt ein fern vom Telefon aufgezeichnetes Training in keinem der beiden Dateiprotokolle von Garmin als neu: 0.11.1 fragte das neuere und fand auch dort kein Training. Eine Synchronisierung liest jetzt zusaetzlich einmal jede Datei, die die Uhr haelt, und nimmt die seit dem Hinzufuegen der Uhr aufgezeichneten Trainings, die das Telefon nicht hat, was auch immer die Synchronisiert-Markierung der Uhr sagt. Noch nicht an einer Uhr erprobt.
- **Garmin: Synchronisierungsdetails** zeigen die ganze Liste nach Typ, mit der Zahl der Dateien, die die Uhr als synchronisiert markiert, und zaehlen die Liste des neueren Dienstes nach Typ, statt sie nach sechzig Eintraegen abzuschneiden.
- **Korrekturen:** Die Synchronisierungsdetails nennen, was einer gehaltenen Verbindung das Funkmodul nahm, statt "another task".

### Italiano

- **Garmin: gli allenamenti mancanti si cercano nell'intero elenco dei file dell'orologio (#144).** Un Fenix 6X non considera nuovo un allenamento registrato lontano dal telefono, in nessuno dei due protocolli file di Garmin: 0.11.1 ha chiesto a quello piu recente e nemmeno li ha trovato un allenamento. Una sincronizzazione ora legge anche, una volta, tutti i file che l'orologio contiene e prende gli allenamenti registrati da quando l'orologio e stato aggiunto che il telefono non ha, qualunque cosa dica il segno di sincronizzato dell'orologio. Non ancora provato su un orologio.
- **Garmin: Dettagli della sincronizzazione** mostra l'intero elenco per tipo, con quanti file l'orologio segna come sincronizzati, e conta per tipo l'elenco del servizio nuovo invece di tagliarlo a sessanta voci.
- **Correzioni:** Dettagli della sincronizzazione dice cosa ha tolto la radio a una connessione mantenuta invece di "another task".

### Eesti

- **Garmin: puuduvaid treeninguid otsitakse kella kogu faililoendist (#144).** Fenix 6X ei loe telefonist eemal salvestatud treeningut uueks kummaski Garmini failiprotokollis: 0.11.1 kusis uuemalt ega leidnud ka sealt uhtegi treeningut. Sunkroonimine loeb nuud lisaks uhe korra koik kellas olevad failid ja votab need parast kella lisamist salvestatud treeningud, mida telefonis ei ole, mida iganes kella sunkroonitud-margis utleb. Kellal veel proovimata.
- **Garmin: Sunkroonimise uksikasjad** naitavad kogu loendit tuubi kaupa koos sellega, mitu faili on kell sunkroonituks margistanud, ning loendavad uuema teenuse loendit tuubi kaupa, selle asemel et see kuuekumne kirje jarel ara loigata.
- **Parandused:** Sunkroonimise uksikasjad nimetavad, mis vottis hoitud uhenduselt raadio, mitte "another task".

### Portugues

- **Garmin: os treinos em falta sao procurados na lista completa de ficheiros do relogio (#144).** Um Fenix 6X nao conta como novo um treino gravado longe do telemovel, em nenhum dos dois protocolos de ficheiros da Garmin: a 0.11.1 perguntou ao mais recente e tambem ai nao encontrou nenhum treino. Uma sincronizacao le agora tambem, uma vez, todos os ficheiros que o relogio tem e leva os treinos gravados desde que o relogio foi adicionado que o telemovel nao tem, diga o que disser a marca de sincronizado do relogio. Ainda nao experimentado num relogio.
- **Garmin: Detalhes da sincronizacao** mostra a lista completa por tipo, com quantos ficheiros o relogio marca como sincronizados, e conta por tipo a lista do servico novo em vez de a cortar nas sessenta entradas.
- **Correcoes:** Detalhes da sincronizacao diz o que tirou o radio a uma ligacao mantida em vez de "another task".

## 0.11.1 - 2026-12-21

### English

- **Garmin: a workout recorded away from the phone (#144).** A watch that announces new files through Garmin's newer file service is now asked there too, after its older file list, on a sync and on the held connection. A Fenix 6X never put such a workout in the older list. A file the older list brought is not fetched twice. Finished on 18 December and left out of the releases since; not yet tried on a watch.
- **Garmin: Sync details say more:** the types of the files a watch announces, what the newer service lists, the transport of each connection, and what asked a held connection for the radio.
- **Huawei: Show as a Huawei phone (experimental).** A switch beside Phone GPS for workouts answers the band as a Huawei phone, for a Band 9 that offers Outdoor cycle only to one. Off by default; not yet tried on a band.
- **Huawei: the phone's position as the band connects.** With Phone GPS for workouts on, the band's question is answered as Huawei's own app answers it, exact only within 100 metres and with the precise permission, else rounded to about a kilometre. The privacy policy says so; its date stays.
- **Fixes:** a Huawei band stops vibrating when a call ends (checked on a Band 11); a Garmin watch's question about a file transfer is answered.

### Espanol

- **Garmin: un entrenamiento grabado lejos del telefono (#144).** A un reloj que anuncia archivos nuevos por el servicio de archivos mas reciente de Garmin ahora tambien se le pregunta ahi, despues de su lista antigua, en una sincronizacion y en la conexion mantenida. Un Fenix 6X nunca ponia ese entrenamiento en la lista antigua. Un archivo que trajo la lista antigua no se descarga dos veces. Terminado el 18 de diciembre y dejado fuera de las versiones desde entonces; aun sin probar en un reloj.
- **Garmin: Detalles de sincronizacion dice mas:** los tipos de los archivos que anuncia el reloj, lo que lista el servicio nuevo, el transporte de cada conexion y que pidio la radio a una conexion mantenida.
- **Huawei: Mostrar como telefono Huawei (experimental).** Un interruptor junto a GPS del telefono para entrenamientos responde a la pulsera como un telefono Huawei, para una Band 9 que solo ofrece el ciclismo al aire libre a uno. Desactivado por defecto; aun sin probar en una pulsera.
- **Huawei: la posicion del telefono al conectar la pulsera.** Con GPS del telefono para entrenamientos activado, la pregunta de la pulsera se responde como lo hace la app de Huawei, exacta solo dentro de 100 metros y con el permiso preciso, y si no redondeada a cerca de un kilometro. La politica de privacidad lo dice; su fecha no cambia.
- **Correcciones:** una pulsera Huawei deja de vibrar cuando termina una llamada (comprobado en una Band 11); se responde la pregunta de un reloj Garmin sobre una transferencia de archivos.

### Deutsch

- **Garmin: ein fern vom Telefon aufgezeichnetes Training (#144).** Eine Uhr, die neue Dateien ueber Garmins neueren Dateidienst ankuendigt, wird jetzt auch dort gefragt, nach ihrer aelteren Dateiliste, bei einer Synchronisierung und auf der gehaltenen Verbindung. Eine Fenix 6X fuehrte ein solches Training nie in der aelteren Liste. Eine Datei, die die aeltere Liste brachte, wird nicht zweimal geholt. Am 18. Dezember fertig und seither in den Versionen ausgelassen; noch nicht an einer Uhr erprobt.
- **Garmin: Synchronisierungsdetails sagen mehr:** die Typen der Dateien, die eine Uhr ankuendigt, was der neuere Dienst auflistet, den Transport jeder Verbindung und was eine gehaltene Verbindung um das Funkmodul bat.
- **Huawei: Als Huawei-Telefon ausgeben (experimentell).** Ein Schalter neben Telefon-GPS fuer Trainings antwortet dem Armband als Huawei-Telefon, fuer ein Band 9, das Radfahren im Freien nur einem solchen anbietet. Standardmaessig aus; noch nicht an einem Armband erprobt.
- **Huawei: die Position des Telefons beim Verbinden des Armbands.** Mit Telefon-GPS fuer Trainings wird die Frage des Armbands beantwortet, wie Huaweis eigene App es tut, genau nur innerhalb von 100 Metern und mit der genauen Berechtigung, sonst auf etwa einen Kilometer gerundet. Die Datenschutzerklaerung sagt es; ihr Datum bleibt.
- **Korrekturen:** ein Huawei-Armband hoert auf zu vibrieren, wenn ein Anruf endet (an einem Band 11 geprueft); die Frage einer Garmin-Uhr nach einer Dateiuebertragung wird beantwortet.

### Italiano

- **Garmin: un allenamento registrato lontano dal telefono (#144).** A un orologio che annuncia nuovi file tramite il servizio file piu recente di Garmin ora si chiede anche li, dopo il suo elenco piu vecchio, in una sincronizzazione e sulla connessione mantenuta. Un Fenix 6X non metteva mai un allenamento simile nell'elenco piu vecchio. Un file portato dall'elenco piu vecchio non viene scaricato due volte. Finito il 18 dicembre e lasciato fuori dalle versioni da allora; non ancora provato su un orologio.
- **Garmin: Dettagli della sincronizzazione dice di piu:** i tipi dei file che un orologio annuncia, cosa elenca il servizio nuovo, il trasporto di ogni connessione e cosa ha chiesto la radio a una connessione mantenuta.
- **Huawei: Presentati come telefono Huawei (sperimentale).** Un interruttore accanto a GPS del telefono per gli allenamenti risponde al braccialetto come un telefono Huawei, per un Band 9 che offre il ciclismo all'aperto solo a uno. Disattivato per impostazione predefinita; non ancora provato su un braccialetto.
- **Huawei: la posizione del telefono quando il braccialetto si connette.** Con GPS del telefono per gli allenamenti attivo, alla domanda del braccialetto si risponde come fa l'app di Huawei, esatta solo entro 100 metri e con l'autorizzazione precisa, altrimenti arrotondata a circa un chilometro. L'informativa sulla privacy lo dice; la sua data resta.
- **Correzioni:** un braccialetto Huawei smette di vibrare quando una chiamata termina (verificato su un Band 11); si risponde alla domanda di un orologio Garmin su un trasferimento di file.

### Eesti

- **Garmin: telefonist eemal salvestatud treening (#144).** Kellalt, mis teatab uutest failidest Garmini uuema failiteenuse kaudu, kusitakse nuud ka sealt, parast vanemat faililoendit, nii sunkroonimisel kui ka hoitud uhenduses. Fenix 6X ei pannud sellist treeningut kunagi vanemasse loendisse. Faili, mille toi vanem loend, ei laadita kaks korda. Valmis 18. detsembril ja jai sellest ajast versioonidest valja; kellal veel proovimata.
- **Garmin: Sunkroonimise uksikasjad utlevad rohkem:** kella teatatud failide tuubid, mida uuem teenus loetleb, iga uhenduse transport ja mis kusis hoitud uhenduselt raadiot.
- **Huawei: Esitle end Huawei telefonina (katseline).** Luliti valiku Telefoni GPS treeningute jaoks korval vastab kaevorule Huawei telefonina, Band 9 jaoks, mis pakub valisrattasoitu ainult sellisele. Vaikimisi valjas; kaevorul veel proovimata.
- **Huawei: telefoni asukoht kaevoru uhendumisel.** Kui Telefoni GPS treeningute jaoks on sees, vastatakse kaevoru kusimusele nii, nagu vastab Huawei oma rakendus: tapselt ainult 100 meetri piires ja tapse loaga, muidu umardatult umbes kilomeetrini. Privaatsuspoliitika utleb seda; selle kuupaev jaab samaks.
- **Parandused:** Huawei kaevoru lopetab vibreerimise, kui kone lopeb (kontrollitud Band 11-ga); Garmini kella kusimusele failiedastuse kohta vastatakse.

### Portugues

- **Garmin: um treino gravado longe do telemovel (#144).** A um relogio que anuncia ficheiros novos pelo servico de ficheiros mais recente da Garmin pergunta-se agora tambem ai, depois da lista antiga, numa sincronizacao e na ligacao mantida. Um Fenix 6X nunca punha um treino desses na lista antiga. Um ficheiro trazido pela lista antiga nao e descarregado duas vezes. Terminado a 18 de dezembro e deixado de fora das versoes desde entao; ainda nao experimentado num relogio.
- **Garmin: Detalhes da sincronizacao diz mais:** os tipos dos ficheiros que um relogio anuncia, o que o servico novo lista, o transporte de cada ligacao e o que pediu o radio a uma ligacao mantida.
- **Huawei: Apresentar como telemovel Huawei (experimental).** Um interruptor ao lado de GPS do telemovel para treinos responde a pulseira como um telemovel Huawei, para uma Band 9 que so oferece o ciclismo ao ar livre a um. Desligado por omissao; ainda nao experimentado numa pulseira.
- **Huawei: a posicao do telemovel quando a pulseira se liga.** Com GPS do telemovel para treinos ligado, a pergunta da pulseira e respondida como a app da Huawei responde, exata apenas dentro de 100 metros e com a permissao precisa, caso contrario arredondada a cerca de um quilometro. A politica de privacidade di-lo; a data mantem-se.
- **Correcoes:** uma pulseira Huawei para de vibrar quando uma chamada termina (verificado numa Band 11); a pergunta de um relogio Garmin sobre uma transferencia de ficheiros e respondida.

## 0.11.0 - 2026-12-20

### English

- **Your phone workout on a Huawei band.** With OpenVitals 2.23.0, a run, walk or ride recorded on the phone shows on a band that can display a phone's workout, with its time, distance, speed, climb and calories, and the band's heart rate and cadence go back to the recording. Not yet tried on a band.
- **AirPods and Beats through LibrePods.** The heart rate LibrePods writes to Health Connect from AirPods Pro 3 is read back as their live heart rate while an app records with them; OpenWatch opens no link to the earbuds and writes nothing. Add them with Add a device.
- **Huawei: pair with your Huawei ID, or pair again.** A band set up with the Huawei Health app pairs with its Huawei ID and needs no reset; the ID can be changed in Band settings. A band paired with another app shows Pair again, which keeps its settings and history.
- **Huawei: more from the band.** A Stress switch in Band settings, with a one-minute measurement where the band asks for it; basic sleep without TruSleep; the altitude through the day on Band data, from a band with a barometer; Outdoor cycle on a Band 9 or 11 with Phone GPS for workouts on; heart rate zones and music that follows the phone; live heart rate for an app's recording; and Sync details to send in a report.
- **Fixes:** a Huawei workout's route is now read from the band, with altitudes from the elevation tiles (0.10.0 claimed it and did not); Pair a watch lists a Band 9 that advertises only its name; a band out of reach no longer closes the app; a slow batch of a band's series is waited for and kept as it comes; Home says "Open to see the heart rate live" for a device that only streams.

### Espanol

- **Tu entrenamiento del telefono en una pulsera Huawei.** Con OpenVitals 2.23.0, una carrera, caminata o salida en bici grabada en el telefono aparece en una pulsera que puede mostrar el entrenamiento de un telefono, con su tiempo, distancia, velocidad, desnivel y calorias, y la frecuencia cardiaca y la cadencia de la pulsera vuelven a la grabacion. Aun no se ha probado con una pulsera.
- **AirPods y Beats a traves de LibrePods.** La frecuencia cardiaca que LibrePods escribe en Health Connect desde unos AirPods Pro 3 se lee de vuelta como su frecuencia cardiaca en directo mientras una app graba con ellos; OpenWatch no abre ninguna conexion con los auriculares y no escribe nada. Se anaden con Anadir un dispositivo.
- **Huawei: emparejar con tu ID de Huawei, o emparejar de nuevo.** Una pulsera configurada con la app Huawei Health se empareja con su ID de Huawei sin restablecerla; el ID se cambia en los ajustes de la pulsera. Una pulsera emparejada con otra app muestra Emparejar de nuevo, que conserva sus ajustes y su historial.
- **Huawei: mas de la pulsera.** Un interruptor de Estres en los ajustes de la pulsera, con una medicion de un minuto cuando la pulsera la pide; sueno basico sin TruSleep; la altitud a lo largo del dia en los datos de la pulsera, de una pulsera con barometro; Ciclismo al aire libre en una Band 9 u 11 con GPS del telefono para entrenamientos activado; zonas de frecuencia cardiaca y musica que sigue al telefono; frecuencia cardiaca en directo para la grabacion de una app; y Detalles de sincronizacion para enviar en un informe.
- **Correcciones:** la ruta de un entrenamiento Huawei se lee ahora de la pulsera, con las altitudes de las teselas de elevacion (0.10.0 lo decia y no lo hacia); Emparejar un reloj muestra una Band 9 que solo anuncia su nombre; una pulsera fuera de alcance ya no cierra la app; un lote lento de una serie de la pulsera se espera y se guarda segun llega; Inicio dice "Abre para ver la frecuencia cardiaca en directo" para un dispositivo que solo transmite.

### Deutsch

- **Dein Telefon-Training auf einem Huawei-Armband.** Mit OpenVitals 2.23.0 erscheint ein auf dem Telefon aufgezeichneter Lauf, Spaziergang oder eine Radfahrt auf einem Armband, das das Training eines Telefons anzeigen kann, mit Zeit, Strecke, Tempo, Anstieg und Kalorien, und Herzfrequenz und Kadenz des Armbands fliessen in die Aufzeichnung zurueck. Noch nicht mit einem Armband ausprobiert.
- **AirPods und Beats ueber LibrePods.** Die Herzfrequenz, die LibrePods von AirPods Pro 3 nach Health Connect schreibt, wird als ihre Live-Herzfrequenz zurueckgelesen, waehrend eine App damit aufzeichnet; OpenWatch oeffnet keine Verbindung zu den Ohrhoerern und schreibt nichts. Hinzufuegen mit Geraet hinzufuegen.
- **Huawei: mit deiner Huawei-ID koppeln, oder erneut koppeln.** Ein mit der App Huawei Health eingerichtetes Armband koppelt mit seiner Huawei-ID ohne Zuruecksetzen; die ID laesst sich in den Armbandeinstellungen aendern. Ein mit einer anderen App gekoppeltes Armband zeigt Erneut koppeln, das seine Einstellungen und seinen Verlauf behaelt.
- **Huawei: mehr vom Armband.** Ein Stress-Schalter in den Armbandeinstellungen, mit einer einminuetigen Messung, wo das Armband sie verlangt; einfacher Schlaf ohne TruSleep; die Hoehe ueber den Tag in den Armbanddaten, von einem Armband mit Barometer; Radfahren im Freien auf einem Band 9 oder 11 mit eingeschaltetem Telefon-GPS fuer Trainings; Herzfrequenzzonen und Musik, die dem Telefon folgt; Live-Herzfrequenz fuer die Aufzeichnung einer App; und Synchronisierungsdetails fuer einen Bericht.
- **Korrekturen:** die Route eines Huawei-Trainings wird jetzt vom Armband gelesen, mit Hoehen aus den Hoehenkacheln (0.10.0 behauptete es, ohne es zu tun); Uhr koppeln listet ein Band 9, das nur seinen Namen sendet; ein Armband ausser Reichweite schliesst die App nicht mehr; ein langsamer Stapel einer Armband-Reihe wird abgewartet und beim Eintreffen gespeichert; die Startseite sagt "Oeffnen, um die Herzfrequenz live zu sehen" fuer ein Geraet, das nur streamt.

### Italiano

- **Il tuo allenamento del telefono su un braccialetto Huawei.** Con OpenVitals 2.23.0, una corsa, camminata o uscita in bici registrata sul telefono compare su un braccialetto che puo mostrare l'allenamento di un telefono, con tempo, distanza, velocita, dislivello e calorie, e la frequenza cardiaca e la cadenza del braccialetto tornano nella registrazione. Non ancora provato su un braccialetto.
- **AirPods e Beats tramite LibrePods.** La frequenza cardiaca che LibrePods scrive in Health Connect dagli AirPods Pro 3 viene riletta come la loro frequenza cardiaca in tempo reale mentre un'app registra con essi; OpenWatch non apre alcun collegamento con gli auricolari e non scrive nulla. Si aggiungono con Aggiungi un dispositivo.
- **Huawei: associa con il tuo ID Huawei, o associa di nuovo.** Un braccialetto configurato con l'app Huawei Health si associa con il suo ID Huawei senza ripristino; l'ID si cambia nelle impostazioni del braccialetto. Un braccialetto associato a un'altra app mostra Associa di nuovo, che mantiene impostazioni e storico.
- **Huawei: di piu dal braccialetto.** Un interruttore Stress nelle impostazioni del braccialetto, con una misurazione di un minuto dove il braccialetto la chiede; sonno di base senza TruSleep; l'altitudine durante il giorno nei dati del braccialetto, da un braccialetto con barometro; Ciclismo all'aperto su una Band 9 o 11 con GPS del telefono per gli allenamenti attivo; zone di frequenza cardiaca e musica che segue il telefono; frequenza cardiaca in tempo reale per la registrazione di un'app; e Dettagli della sincronizzazione da inviare in una segnalazione.
- **Correzioni:** il percorso di un allenamento Huawei ora viene letto dal braccialetto, con le altitudini dalle tessere di elevazione (0.10.0 lo diceva senza farlo); Associa un orologio elenca una Band 9 che annuncia solo il suo nome; un braccialetto fuori portata non chiude piu l'app; un lotto lento di una serie del braccialetto viene atteso e salvato man mano; la Home dice "Apri per vedere la frequenza cardiaca in tempo reale" per un dispositivo che trasmette soltanto.

### Eesti

- **Sinu telefoni treening Huawei kaevorul.** OpenVitals 2.23.0-ga ilmub telefonis salvestatud jooks, kond voi rattasoit kaevorule, mis oskab telefoni treeningut naidata, koos aja, vahemaa, kiiruse, tousu ja kaloritega, ning kaevoru pulss ja kadents lahevad salvestusse tagasi. Kaevoruga veel proovimata.
- **AirPods ja Beats LibrePodsi kaudu.** Pulss, mille LibrePods AirPods Pro 3-lt Health Connecti kirjutab, loetakse tagasi nende reaalajas pulsina, kui moni rakendus nendega salvestab; OpenWatch ei ava korvaklappidega uhendust ega kirjuta midagi. Lisa need nupuga Lisa seade.
- **Huawei: seo oma Huawei ID-ga voi seo uuesti.** Rakendusega Huawei Health seadistatud kaevoru seob end oma Huawei ID-ga ilma lahtestamata; ID-d saab muuta kaevoru seadetes. Teise rakendusega seotud kaevoru naitab nuppu Seo uuesti, mis hoiab alles selle seaded ja ajaloo.
- **Huawei: kaevorult rohkem.** Stressi luliti kaevoru seadetes, uheminutilise mootmisega, kus kaevoru seda nouab; lihtne uni ilma TruSleepita; korgus paeva jooksul kaevoru andmetes, baromeetriga kaevorult; Rattasoit valjas Band 9 voi 11 peal, kui Telefoni GPS treeningute jaoks on sees; pulsitsoonid ja telefoni jargiv muusika; reaalajas pulss rakenduse salvestusele; ja sunkroonimise uksikasjad aruandesse saatmiseks.
- **Parandused:** Huawei treeningu marsruut loetakse nuud kaevorult, korgustega korgusandmete ruutudest (0.10.0 vaitis seda, kuid ei teinud); Seo kell naitab Band 9, mis edastab ainult oma nime; leviulatusest valjas kaevoru ei sulge enam rakendust; kaevoru andmeseeria aeglast partiid oodatakse ja see salvestatakse saabumisel; Avaleht utleb "Ava, et naha pulssi reaalajas" seadme kohta, mis ainult voogedastab.

### Portugues

- **O seu treino do telemovel numa pulseira Huawei.** Com o OpenVitals 2.23.0, uma corrida, caminhada ou volta de bicicleta gravada no telemovel aparece numa pulseira que consegue mostrar o treino de um telemovel, com o tempo, a distancia, a velocidade, a subida e as calorias, e a frequencia cardiaca e a cadencia da pulseira voltam para a gravacao. Ainda nao experimentado numa pulseira.
- **AirPods e Beats atraves do LibrePods.** A frequencia cardiaca que o LibrePods escreve no Health Connect a partir de uns AirPods Pro 3 e lida de volta como a frequencia cardiaca em direto deles enquanto uma app grava com eles; o OpenWatch nao abre ligacao aos auriculares nem escreve nada. Adicione-os com Adicionar um dispositivo.
- **Huawei: emparelhar com o seu ID Huawei, ou emparelhar de novo.** Uma pulseira configurada com a app Huawei Health emparelha com o seu ID Huawei sem reposicao; o ID muda-se nas definicoes da pulseira. Uma pulseira emparelhada com outra app mostra Emparelhar novamente, que mantem as definicoes e o historico.
- **Huawei: mais da pulseira.** Um interruptor de Stress nas definicoes da pulseira, com uma medicao de um minuto onde a pulseira a pede; sono basico sem TruSleep; a altitude ao longo do dia nos dados da pulseira, de uma pulseira com barometro; Ciclismo ao ar livre numa Band 9 ou 11 com GPS do telemovel para treinos ligado; zonas de frequencia cardiaca e musica que segue o telemovel; frequencia cardiaca em direto para a gravacao de uma app; e Detalhes da sincronizacao para enviar num relatorio.
- **Correcoes:** a rota de um treino Huawei e agora lida da pulseira, com as altitudes dos mosaicos de elevacao (o 0.10.0 dizia-o e nao o fazia); Emparelhar um relogio mostra uma Band 9 que so anuncia o nome; uma pulseira fora de alcance ja nao fecha a app; um lote lento de uma serie da pulseira e esperado e guardado a medida que chega; o Inicio diz "Abra para ver a frequencia cardiaca em direto" para um dispositivo que so transmite.

## 0.10.0 - 2026-12-19

### English

- **Huawei and Honor bands and watches.** OpenWatch pairs with bands and watches of Huawei's own Bluetooth protocol, with no Huawei app or account, from Pair a watch; a band in pairing mode is found by a Classic Bluetooth search beside the usual scan. Tried on a HUAWEI Band 11; the other models of the supported devices list have not been tried. The Huawei Health app must not run beside OpenWatch.
- **Huawei: health data to Health Connect.** Steps, distance, active calories, heart rate, resting heart rate, blood oxygen, sleep with its stages, heart rate variability, and workouts with their heart rate, speed, route and VO2 max. Stress, sleep score, mood and sleep apnea risk are on the band's data screen. The first sync reads the last 30 days.
- **Huawei: the band beside the phone.** The phone's notifications and calls with replies, music controls, find phone, find band, the weather, the calendar, alarms, band settings, watch faces, a camera shutter and the phone's GPS for a workout started on the band.
- **New permissions,** asked only when you switch the feature on: the camera, for the band's shutter, and the location, including all the time, for the band's workout GPS. OpenWatch says what the location is for before asking.

### Espanol

- **Pulseras y relojes Huawei y Honor.** OpenWatch se empareja con pulseras y relojes del protocolo Bluetooth propio de Huawei, sin app ni cuenta de Huawei, desde Emparejar un reloj; una pulsera en modo de emparejamiento se encuentra con una busqueda Bluetooth clasica junto al escaneo habitual. Probado con una HUAWEI Band 11; los demas modelos de la lista de dispositivos compatibles no se han probado. La app Huawei Health no debe funcionar junto a OpenWatch.
- **Huawei: datos de salud a Health Connect.** Pasos, distancia, calorias activas, frecuencia cardiaca, frecuencia cardiaca en reposo, oxigeno en sangre, sueno con sus fases, variabilidad de la frecuencia cardiaca y entrenamientos con su frecuencia cardiaca, velocidad, ruta y VO2 max. El estres, la puntuacion del sueno, el estado de animo y el riesgo de apnea del sueno estan en la pantalla de datos de la pulsera. La primera sincronizacion lee los ultimos 30 dias.
- **Huawei: la pulsera junto al telefono.** Notificaciones y llamadas del telefono con respuestas, controles de musica, buscar el telefono, buscar la pulsera, el tiempo, el calendario, alarmas, ajustes de la pulsera, esferas, un disparador de la camara y el GPS del telefono para un entrenamiento iniciado en la pulsera.
- **Permisos nuevos,** pedidos solo al activar la funcion: la camara, para el disparador de la pulsera, y la ubicacion, tambien todo el tiempo, para el GPS de los entrenamientos de la pulsera. OpenWatch explica para que es la ubicacion antes de pedirla.

### Deutsch

- **Huawei- und Honor-Armbaender und -Uhren.** OpenWatch koppelt Armbaender und Uhren mit Huaweis eigenem Bluetooth-Protokoll, ohne Huawei-App oder -Konto, ueber Uhr koppeln; ein Armband im Kopplungsmodus wird neben der ueblichen Suche per klassischer Bluetooth-Suche gefunden. Getestet mit einem HUAWEI Band 11; die anderen Modelle der Liste unterstuetzter Geraete sind nicht getestet. Die App Huawei Health darf nicht neben OpenWatch laufen.
- **Huawei: Gesundheitsdaten nach Health Connect.** Schritte, Strecke, aktive Kalorien, Herzfrequenz, Ruheherzfrequenz, Blutsauerstoff, Schlaf mit seinen Phasen, Herzfrequenzvariabilitaet und Trainings mit Herzfrequenz, Tempo, Route und VO2max. Stress, Schlafwert, Stimmung und Schlafapnoe-Risiko stehen auf dem Datenbildschirm des Armbands. Die erste Synchronisierung liest die letzten 30 Tage.
- **Huawei: das Armband neben dem Telefon.** Benachrichtigungen und Anrufe des Telefons mit Antworten, Musiksteuerung, Telefon finden, Armband finden, das Wetter, der Kalender, Wecker, Armband-Einstellungen, Zifferblaetter, ein Kamera-Ausloeser und das GPS des Telefons fuer ein auf dem Armband gestartetes Training.
- **Neue Berechtigungen,** erst beim Einschalten der Funktion abgefragt: die Kamera, fuer den Ausloeser des Armbands, und der Standort, auch jederzeit, fuer das GPS der Armband-Trainings. OpenWatch sagt vor der Abfrage, wofuer der Standort gebraucht wird.

### Italiano

- **Braccialetti e orologi Huawei e Honor.** OpenWatch si associa a braccialetti e orologi con il protocollo Bluetooth di Huawei, senza app ne account Huawei, da Associa un orologio; un braccialetto in modalita di associazione viene trovato con una ricerca Bluetooth classica accanto alla solita scansione. Provato con una HUAWEI Band 11; gli altri modelli dell'elenco dei dispositivi supportati non sono stati provati. L'app Huawei Health non deve funzionare accanto a OpenWatch.
- **Huawei: dati di salute in Health Connect.** Passi, distanza, calorie attive, frequenza cardiaca, frequenza cardiaca a riposo, ossigeno nel sangue, sonno con le sue fasi, variabilita della frequenza cardiaca e allenamenti con frequenza cardiaca, velocita, percorso e VO2 max. Stress, punteggio del sonno, umore e rischio di apnea notturna sono nella schermata dei dati del braccialetto. La prima sincronizzazione legge gli ultimi 30 giorni.
- **Huawei: il braccialetto accanto al telefono.** Notifiche e chiamate del telefono con risposte, controlli della musica, trova il telefono, trova il braccialetto, il meteo, il calendario, sveglie, impostazioni del braccialetto, quadranti, uno scatto remoto della fotocamera e il GPS del telefono per un allenamento avviato sul braccialetto.
- **Nuovi permessi,** chiesti solo quando attivi la funzione: la fotocamera, per lo scatto dal braccialetto, e la posizione, anche sempre, per il GPS degli allenamenti del braccialetto. OpenWatch spiega a cosa serve la posizione prima di chiederla.

### Eesti

- **Huawei ja Honori kaevorud ja kellad.** OpenWatch seob Huawei enda Bluetoothi protokolliga kaevorud ja kellad ilma Huawei rakenduse ja kontota, menuust Seo kell; sidumisreziimis kaevoru leitakse tavalise otsingu korval klassikalise Bluetoothi otsinguga. Proovitud HUAWEI Band 11-ga; teisi toetatud seadmete loendi mudeleid pole proovitud. Rakendus Huawei Health ei tohi tootada OpenWatchi korval.
- **Huawei: terviseandmed Health Connecti.** Sammud, vahemaa, aktiivsed kalorid, pulss, puhkepulss, vere hapnikusisaldus, uni koos faasidega, pulsi varieeruvus ning treeningud koos pulsi, kiiruse, marsruudi ja VO2 maxiga. Stress, une skoor, meeleolu ja uneapnoe risk on kaevoru andmete ekraanil. Esimene sunkroonimine loeb viimased 30 paeva.
- **Huawei: kaevoru telefoni korval.** Telefoni teavitused ja koned koos vastustega, muusika juhtimine, leia telefon, leia kaevoru, ilm, kalender, aratused, kaevoru seaded, kellasihverplaadid, kaamera paastik ja telefoni GPS kaevorul alustatud treeningu jaoks.
- **Uued load,** kusitakse alles funktsiooni sisselulitamisel: kaamera kaevoru paastiku jaoks ja asukoht, ka kogu aeg, kaevoru treeningute GPS-i jaoks. OpenWatch utleb enne kusimist, milleks asukohta vaja on.

### Portugues

- **Pulseiras e relogios Huawei e Honor.** O OpenWatch emparelha pulseiras e relogios do protocolo Bluetooth proprio da Huawei, sem app nem conta Huawei, a partir de Emparelhar um relogio; uma pulseira em modo de emparelhamento e encontrada por uma pesquisa Bluetooth classica ao lado da pesquisa habitual. Testado com uma HUAWEI Band 11; os outros modelos da lista de dispositivos suportados nao foram testados. A app Huawei Health nao deve funcionar ao lado do OpenWatch.
- **Huawei: dados de saude para o Health Connect.** Passos, distancia, calorias ativas, frequencia cardiaca, frequencia cardiaca em repouso, oxigenio no sangue, sono com as suas fases, variabilidade da frequencia cardiaca e treinos com frequencia cardiaca, velocidade, rota e VO2 max. O stress, a pontuacao do sono, o estado de espirito e o risco de apneia do sono estao no ecra de dados da pulseira. A primeira sincronizacao le os ultimos 30 dias.
- **Huawei: a pulseira ao lado do telemovel.** Notificacoes e chamadas do telemovel com respostas, controlos de musica, encontrar o telemovel, encontrar a pulseira, o tempo, o calendario, alarmes, definicoes da pulseira, mostradores, um disparador da camara e o GPS do telemovel para um treino iniciado na pulseira.
- **Novas permissoes,** pedidas so quando ativa a funcao: a camara, para o disparador da pulseira, e a localizacao, tambem sempre, para o GPS dos treinos da pulseira. O OpenWatch explica para que serve a localizacao antes de a pedir.

## 0.9.4 - 2026-12-18

### English

- **Wear OS: a run after a walk or a ride the watch started by itself is found.** With Start workouts by itself on, eight minutes of running end the walk, and three at a run's cadence end the ride, where the run began, and the run is recorded on its own. A run at the end of a walk already offered is offered on its own.
- **Wear OS: a stroll counts.** A walk minute needs 80 steps, not 90.
- **Wear OS: a detected workout has no sweat loss estimate,** as it would start late.

### Espanol

- **Wear OS: se detecta la carrera que sigue a una caminata o a una salida en bici que el reloj inicio por si mismo.** Con Iniciar entrenamientos automaticamente activado, ocho minutos de carrera terminan la caminata, y tres a ritmo de carrera la salida en bici, donde empezo la carrera, y la carrera se registra por separado. Una carrera al final de una caminata ya ofrecida se ofrece por separado.
- **Wear OS: un paseo cuenta.** Un minuto de caminata necesita 80 pasos, no 90.
- **Wear OS: un entrenamiento detectado no tiene estimacion de perdida de sudor,** porque empezaria tarde.

### Deutsch

- **Wear OS: ein Lauf nach einem Gehen oder einer Radfahrt, die die Uhr selbst gestartet hat, wird erkannt.** Mit Trainings selbst starten beenden acht Minuten Laufen das Gehen und drei im Lauftakt die Radfahrt, dort, wo der Lauf begann, und der Lauf wird eigens aufgezeichnet. Ein Lauf am Ende eines schon angebotenen Gehens wird eigens angeboten.
- **Wear OS: ein Spaziergang zaehlt.** Eine Minute Gehen braucht 80 Schritte, nicht 90.
- **Wear OS: ein erkanntes Training hat keine Schaetzung des Schweissverlusts,** da sie zu spaet begaenne.

### Italiano

- **Wear OS: si riconosce la corsa dopo una camminata o un giro in bici che l'orologio ha avviato da solo.** Con Avvia gli allenamenti da solo attivo, otto minuti di corsa chiudono la camminata, e tre a ritmo di corsa il giro in bici, dove e iniziata la corsa, e la corsa viene registrata a parte. Una corsa alla fine di una camminata gia proposta viene proposta a parte.
- **Wear OS: una passeggiata conta.** Un minuto di camminata richiede 80 passi, non 90.
- **Wear OS: un allenamento rilevato non ha la stima della perdita di sudore,** perche partirebbe in ritardo.

### Eesti

- **Wear OS: jooks parast kondi voi rattasoitu, mille kell ise alustas, leitakse.** Kui Alustab treeninguid ise on sees, lopetavad kaheksa minutit jooksu kondi ja kolm jooksutempos rattasoidu seal, kus jooks algas, ning jooks salvestatakse eraldi. Jooks juba pakutud kondi lopus pakutakse eraldi.
- **Wear OS: jalutuskaik loeb.** Kondi minut vajab 80 sammu, mitte 90.
- **Wear OS: tuvastatud treeningul pole higikao hinnangut,** sest see algaks hiljaks.

### Portugues

- **Wear OS: a corrida depois de uma caminhada ou de um passeio de bicicleta que o relogio iniciou sozinho e detetada.** Com Iniciar treinos automaticamente ligado, oito minutos de corrida terminam a caminhada, e tres a ritmo de corrida o passeio de bicicleta, onde a corrida comecou, e a corrida e registada a parte. Uma corrida no fim de uma caminhada ja proposta e proposta a parte.
- **Wear OS: um passeio a pe conta.** Um minuto de caminhada precisa de 80 passos, nao 90.
- **Wear OS: um treino detetado nao tem estimativa da perda de suor,** porque comecaria tarde.

## 0.9.3 - 2026-12-17

### English

- **Wear OS: an ECG is kept.** An ECG measured on a Samsung watch is kept on the watch for a month with its trace, and the phone collects it at each sync. An app you allow on the Connected apps screen can read the ECGs of the last 90 days; OpenVitals does not show them yet.
- **Wear OS: a workout without GPS.** After the watch restarted, a workout the phone started there ran without a route. The watch face now says "Tap for GPS", opening the app brings the route back in the same workout, and with Location off the workout screen says "Location is off".
- **Fixes:** a run's dynamics are deleted from the watch after their month, even when no other run follows.

### Espanol

- **Wear OS: el ECG se guarda.** Un ECG medido en un reloj Samsung se guarda en el reloj un mes con su trazado, y el telefono lo recoge en cada sincronizacion. Una app que permitas en la pantalla Apps conectadas puede leer los ECG de los ultimos 90 dias; OpenVitals todavia no los muestra.
- **Wear OS: un entrenamiento sin GPS.** Despues de reiniciar el reloj, un entrenamiento que el telefono iniciaba en el corria sin ruta. La esfera ahora dice "Toca para usar el GPS", abrir la app recupera la ruta en el mismo entrenamiento, y con la ubicacion apagada la pantalla del entrenamiento dice "Ubicacion apagada".
- **Correcciones:** la dinamica de una carrera se borra del reloj pasado su mes, aunque no siga otra carrera.

### Deutsch

- **Wear OS: ein EKG wird aufbewahrt.** Ein auf einer Samsung-Uhr gemessenes EKG bleibt einen Monat mit seiner Kurve auf der Uhr, und das Telefon holt es bei jeder Synchronisierung ab. Eine App, die du auf dem Bildschirm Verbundene Apps zulaesst, kann die EKGs der letzten 90 Tage lesen; OpenVitals zeigt sie noch nicht an.
- **Wear OS: ein Training ohne GPS.** Nach einem Neustart der Uhr lief ein Training, das das Telefon dort startete, ohne Route. Das Zifferblatt sagt jetzt "Fuer GPS tippen", das Oeffnen der App holt die Route im selben Training zurueck, und bei ausgeschaltetem Standort sagt der Trainingsbildschirm "Standort ist aus".
- **Korrekturen:** die Laufdynamik eines Laufs wird nach ihrem Monat von der Uhr geloescht, auch wenn kein weiterer Lauf folgt.

### Italiano

- **Wear OS: l'ECG viene conservato.** Un ECG misurato su un orologio Samsung resta sull'orologio un mese con il suo tracciato, e il telefono lo raccoglie a ogni sincronizzazione. Un'app che autorizzi nella schermata App collegate puo leggere gli ECG degli ultimi 90 giorni; OpenVitals non li mostra ancora.
- **Wear OS: un allenamento senza GPS.** Dopo il riavvio dell'orologio, un allenamento avviato dal telefono sull'orologio andava senza percorso. Il quadrante ora dice "Tocca per il GPS", aprire l'app recupera il percorso nello stesso allenamento, e con la posizione spenta la schermata dell'allenamento dice "Posizione spenta".
- **Correzioni:** la dinamica di una corsa viene cancellata dall'orologio passato il suo mese, anche se non segue un'altra corsa.

### Eesti

- **Wear OS: EKG jaetakse alles.** Samsungi kellaga mootetud EKG jaab kella koos koveraga kuuks ajaks alles, ja telefon korjab selle iga sunkroonimisega. Rakendus, mille lubad ekraanil Uhendatud rakendused, saab lugeda viimase 90 paeva EKG-sid; OpenVitals neid veel ei naita.
- **Wear OS: treening ilma GPS-ita.** Parast kella taaskaivitamist kulges treening, mille telefon kellas kaivitas, ilma marsruudita. Kellaekraan utleb nuud "Puuduta GPS-i jaoks", rakenduse avamine toob marsruudi samas treeningus tagasi, ja valjalulitatud asukoha korral utleb treeninguekraan "Asukoht on valjas".
- **Parandused:** jooksu dunaamika kustutatakse kellast parast kuu moodumist ka siis, kui uut jooksu ei tule.

### Portugues

- **Wear OS: o ECG e guardado.** Um ECG medido num relogio Samsung fica no relogio um mes com o seu tracado, e o telefone recolhe-o em cada sincronizacao. Uma app que permita no ecra Apps ligadas pode ler os ECGs dos ultimos 90 dias; o OpenVitals ainda nao os mostra.
- **Wear OS: um treino sem GPS.** Depois de o relogio reiniciar, um treino que o telefone iniciava nele corria sem percurso. O mostrador diz agora "Toque para usar o GPS", abrir a app recupera o percurso no mesmo treino, e com a localizacao desligada o ecra do treino diz "Localizacao inativa".
- **Correcoes:** a dinamica de uma corrida e apagada do relogio passado o seu mes, mesmo que nao se siga outra corrida.

## 0.9.2 - 2026-12-17

### English

- **Wear OS: recording no longer stops by itself.** When the phone tried to reach a sleeping watch several times, the watch app could crash and, on Android 17, recorded nothing until you opened it: gaps in the heart rate and nights without sleep. The crash is fixed, and an app that does stop comes back the next time the phone connects.
- **Wear OS: one goal screen.** One button goes through the kinds of goal, and a minus and a plus button set its numbers, where there was a list of presets. The numbers you last used are kept.
- **Wear OS: the move reminder is a full-screen card.** The watch buzzes and opens "Time to move", the card closes when you walk, and a button pauses the reminders for today.
- **Wear OS: workout buttons as in Samsung Health.** The back button pauses or resumes, the crown or the bezel turns the pages, and the watch's own water lock replaces the app's: turn it on before a swim.
- **Garmin: floors climbed.** A Garmin watch with a barometer now brings the floors of the day to Health Connect.
- **Fixes:** when entering a weight or a blood pressure on the watch, the first tap after holding a button to the last value counts again.

### Espanol

- **Wear OS: el registro ya no se detiene solo.** Cuando el telefono intentaba llegar varias veces a un reloj dormido, la app del reloj podia fallar y, en Android 17, no registraba nada hasta que la abrias: huecos en la frecuencia cardiaca y noches sin sueno. El fallo esta corregido, y una app que se detenga vuelve la proxima vez que el telefono se conecta.
- **Wear OS: una sola pantalla de objetivo.** Un boton recorre los tipos de objetivo, y un boton de menos y uno de mas fijan sus numeros, donde habia una lista de valores. Se guardan los ultimos numeros que usaste.
- **Wear OS: el recordatorio para moverse ocupa toda la pantalla.** El reloj vibra y abre "Hora de moverse", la tarjeta se cierra cuando caminas, y un boton pausa los recordatorios por hoy.
- **Wear OS: botones de entrenamiento como en Samsung Health.** El boton de atras pausa o reanuda, la corona o el bisel pasa las paginas, y el bloqueo de agua del propio reloj sustituye al de la app: activalo antes de nadar.
- **Garmin: pisos subidos.** Un reloj Garmin con barometro lleva ahora los pisos del dia a Health Connect.
- **Correcciones:** al introducir un peso o una tension arterial en el reloj, el primer toque despues de mantener un boton hasta el ultimo valor vuelve a contar.

### Deutsch

- **Wear OS: die Aufzeichnung hoert nicht mehr von selbst auf.** Wenn das Telefon eine schlafende Uhr mehrmals zu erreichen versuchte, konnte die Uhren-App abstuerzen und zeichnete unter Android 17 nichts mehr auf, bis man sie oeffnete: Luecken in der Herzfrequenz und Naechte ohne Schlaf. Der Absturz ist behoben, und eine App, die doch stehen bleibt, kommt bei der naechsten Verbindung des Telefons zurueck.
- **Wear OS: ein Bildschirm fuer das Ziel.** Eine Taste geht durch die Arten von Zielen, eine Minus- und eine Plus-Taste stellen die Zahlen ein, wo vorher eine Liste mit Vorgaben stand. Die zuletzt benutzten Zahlen bleiben erhalten.
- **Wear OS: die Bewegungserinnerung fuellt den Bildschirm.** Die Uhr vibriert und oeffnet "Zeit fuer Bewegung", die Karte schliesst sich beim Gehen, und eine Taste pausiert die Erinnerungen fuer heute.
- **Wear OS: Trainingstasten wie in Samsung Health.** Die Zurueck-Taste pausiert oder setzt fort, die Krone oder die Luenette blaettert die Seiten, und die Wassersperre der Uhr ersetzt die der App: vor dem Schwimmen einschalten.
- **Garmin: Stockwerke.** Eine Garmin-Uhr mit Barometer bringt die Stockwerke des Tages jetzt zu Health Connect.
- **Korrekturen:** beim Eingeben eines Gewichts oder Blutdrucks auf der Uhr zaehlt das erste Tippen wieder, nachdem eine Taste bis zum letzten Wert gehalten wurde.

### Italiano

- **Wear OS: la registrazione non si ferma piu da sola.** Quando il telefono provava piu volte a raggiungere un orologio in riposo, l'app dell'orologio poteva bloccarsi e, su Android 17, non registrava nulla finche non la aprivi: buchi nella frequenza cardiaca e notti senza sonno. Il blocco e corretto, e un'app che si ferma torna la prossima volta che il telefono si collega.
- **Wear OS: una sola schermata per l'obiettivo.** Un pulsante scorre i tipi di obiettivo, e un pulsante meno e uno piu ne impostano i numeri, dove c'era un elenco di valori. Gli ultimi numeri usati restano salvati.
- **Wear OS: il promemoria movimento e a schermo intero.** L'orologio vibra e apre "E ora di muoversi", la scheda si chiude quando cammini, e un pulsante mette in pausa i promemoria per oggi.
- **Wear OS: pulsanti di allenamento come in Samsung Health.** Il pulsante indietro mette in pausa o riprende, la corona o la ghiera cambia pagina, e il blocco acqua dell'orologio sostituisce quello dell'app: attivalo prima di nuotare.
- **Garmin: piani saliti.** Un orologio Garmin con barometro porta ora i piani del giorno in Health Connect.
- **Correzioni:** inserendo un peso o una pressione sull'orologio, il primo tocco dopo aver tenuto premuto un pulsante fino all'ultimo valore conta di nuovo.

### Eesti

- **Wear OS: salvestamine ei peatu enam iseenesest.** Kui telefon puudis magavat kella mitu korda katte saada, vois kellarakendus kokku joosta ega salvestanud Android 17-s midagi enne, kui selle avasid: lungad pulsis ja ood ilma uneta. Viga on parandatud ja peatunud rakendus tuleb tagasi, kui telefon jargmine kord uhendub.
- **Wear OS: uks eesmargi kuva.** Uks nupp kaib labi eesmargi liigid ning miinus- ja plussnupp maaravad numbrid, kus enne oli valmis valikute loend. Viimati kasutatud numbrid jaavad meelde.
- **Wear OS: liikumise meeldetuletus on taisekraanil.** Kell vibreerib ja avab kaardi "Aeg liikuda", kaart sulgub kondides ja nupp peatab meeldetuletused tanaseks.
- **Wear OS: treeningu nupud nagu Samsung Healthis.** Tagasinupp peatab voi jatkab, kroon voi voru keerab lehti ning rakenduse veeluku asemel on kella enda veelukk: lulita see enne ujumist sisse.
- **Garmin: labitud korrused.** Baromeetriga Garmini kell toob nuud paeva korrused Health Connecti.
- **Parandused:** kellal kaalu voi vererohku sisestades loeb esimene puudutus jalle ka siis, kui nuppu hoiti enne viimase vaartuseni.

### Portugues

- **Wear OS: o registo ja nao para sozinho.** Quando o telemovel tentava chegar varias vezes a um relogio adormecido, a app do relogio podia falhar e, no Android 17, nao registava nada ate a abrir: falhas na frequencia cardiaca e noites sem sono. A falha esta corrigida, e uma app que pare volta da proxima vez que o telemovel se liga.
- **Wear OS: um so ecra de objetivo.** Um botao percorre os tipos de objetivo, e um botao de menos e um de mais definem os numeros, onde havia uma lista de valores. Os ultimos numeros usados ficam guardados.
- **Wear OS: o lembrete para se mexer ocupa o ecra inteiro.** O relogio vibra e abre "Hora de se mexer", o cartao fecha quando caminha, e um botao pausa os lembretes por hoje.
- **Wear OS: botoes de treino como no Samsung Health.** O botao de voltar pausa ou retoma, a coroa ou a luneta muda de pagina, e o bloqueio de agua do proprio relogio substitui o da app: ligue-o antes de nadar.
- **Garmin: andares subidos.** Um relogio Garmin com barometro leva agora os andares do dia para o Health Connect.
- **Correcoes:** ao introduzir um peso ou uma tensao arterial no relogio, o primeiro toque depois de manter um botao ate ao ultimo valor volta a contar.

## 0.9.1 - 2026-12-14

### English

- **Wear OS: a workout follows the watch's font size.** At a large font on a small round watch, a workout's rows ran under the time and onto the page dots. A workout page now keeps its rows between the two: the numbers are set closer, then a size smaller, before the page scrolls, and the labels keep the size you chose. Google Play's review turned the watch app of 0.9.0 down for this.
- **Wear OS: a weight, a blood pressure or another value can be saved on a small watch.** The number stands between a minus and a plus button, with the save button at the foot of the screen. Before, the save button was a thin line on a small watch and was missing at a large font.
- **Fixes:** on a Wear OS watch at a large font, "Start activity" shows both its lines, a button's second line is shown whole, a workout summary no longer breaks a label inside a word, and the heart rate recovery, a running measurement, the always-on screens and the call screen scroll instead of running under the time. The phone app is unchanged.

### Espanol

- **Wear OS: un entrenamiento sigue el tamano de letra del reloj.** Con una letra grande en un reloj redondo pequeno, las filas de un entrenamiento quedaban bajo la hora y sobre los puntos de pagina. Una pagina de entrenamiento mantiene ahora sus filas entre ambos: los numeros se juntan, despues bajan un tamano, antes de que la pagina se desplace, y las etiquetas conservan el tamano que elegiste. La revision de Google Play rechazo por esto la app de reloj de 0.9.0.
- **Wear OS: un peso, una tension arterial u otro valor se puede guardar en un reloj pequeno.** El numero queda entre un boton de menos y uno de mas, con el boton de guardar al pie de la pantalla. Antes, el boton de guardar era una linea fina en un reloj pequeno y faltaba con una letra grande.
- **Correcciones:** en un reloj Wear OS con una letra grande, "Iniciar actividad" muestra sus dos lineas, la segunda linea de un boton se muestra entera, el resumen de un entrenamiento ya no parte una etiqueta dentro de una palabra, y la recuperacion de la frecuencia cardiaca, una medicion en curso, las pantallas siempre activas y la pantalla de llamada se desplazan en lugar de quedar bajo la hora. La app del telefono no cambia.

### Deutsch

- **Wear OS: ein Training folgt der Schriftgroesse der Uhr.** Bei grosser Schrift auf einer kleinen runden Uhr liefen die Zeilen eines Trainings unter die Uhrzeit und auf die Seitenpunkte. Eine Trainingsseite haelt ihre Zeilen jetzt zwischen beiden: die Zahlen ruecken zusammen, werden dann eine Groesse kleiner, bevor die Seite scrollt, und die Beschriftungen behalten die gewaehlte Groesse. Die Pruefung von Google Play hat die Uhren-App von 0.9.0 deswegen abgelehnt.
- **Wear OS: ein Gewicht, ein Blutdruck oder ein anderer Wert laesst sich auf einer kleinen Uhr speichern.** Die Zahl steht zwischen einer Minus- und einer Plus-Taste, die Speichern-Taste am unteren Bildschirmrand. Vorher war die Speichern-Taste auf einer kleinen Uhr eine duenne Linie und fehlte bei grosser Schrift.
- **Korrekturen:** auf einer Wear-OS-Uhr mit grosser Schrift zeigt "Training starten" beide Zeilen, die zweite Zeile einer Taste wird ganz gezeigt, die Trainingszusammenfassung trennt eine Beschriftung nicht mehr mitten im Wort, und die Herzfrequenz-Erholung, eine laufende Messung, die Always-on-Bildschirme und der Anrufbildschirm scrollen, statt unter die Uhrzeit zu laufen. Die Telefon-App ist unveraendert.

### Italiano

- **Wear OS: un allenamento segue la dimensione del carattere dell'orologio.** Con un carattere grande su un orologio rotondo piccolo, le righe di un allenamento finivano sotto l'ora e sopra i punti di pagina. Una pagina di allenamento tiene ora le sue righe tra i due: i numeri si avvicinano, poi scendono di una dimensione, prima che la pagina scorra, e le etichette mantengono la dimensione scelta. La revisione di Google Play ha rifiutato per questo l'app per orologio di 0.9.0.
- **Wear OS: un peso, una pressione o un altro valore si puo salvare su un orologio piccolo.** Il numero sta tra un pulsante meno e uno piu, con il pulsante di salvataggio in fondo allo schermo. Prima, il pulsante di salvataggio era una linea sottile su un orologio piccolo e mancava con un carattere grande.
- **Correzioni:** su un orologio Wear OS con un carattere grande, "Avvia attivita" mostra entrambe le righe, la seconda riga di un pulsante e mostrata intera, il riepilogo di un allenamento non spezza piu un'etichetta dentro una parola, e il recupero della frequenza cardiaca, una misurazione in corso, le schermate sempre attive e la schermata di chiamata scorrono invece di finire sotto l'ora. L'app del telefono non cambia.

### Eesti

- **Wear OS: treening jargib kella kirjasuurust.** Suure kirjaga vaikesel umaral kellal jooksid treeningu read kellaaja alla ja lehepunktide peale. Treeningu leht hoiab nuud oma read nende kahe vahel: numbrid tihenevad, siis lahevad uhe suuruse vorra vaiksemaks, enne kui leht kerima hakkab, ja sildid sailitavad sinu valitud suuruse. Google Play ulevaatus lukkas 0.9.0 kellarakenduse selle parast tagasi.
- **Wear OS: kaalu, vererohu voi muu vaartuse saab vaikesel kellal salvestada.** Number on miinus- ja plussnupu vahel ning salvestamisnupp ekraani allaares. Varem oli salvestamisnupp vaikesel kellal peenike joon ja suure kirjaga puudus.
- **Parandused:** suure kirjaga Wear OS-i kellal naitab "Alusta tegevust" molemat rida, nupu teine rida on naha tervikuna, treeningu kokkuvote ei murra silti enam sona keskelt ning pulsi taastumine, kaimasolev mootmine, alati sees kuvad ja konekuva keritavad, selle asemel et kellaaja alla joosta. Telefonirakendus ei muutu.

### Portugues

- **Wear OS: um treino segue o tamanho de letra do relogio.** Com uma letra grande num relogio redondo pequeno, as linhas de um treino ficavam por baixo da hora e por cima dos pontos de pagina. Uma pagina de treino mantem agora as linhas entre os dois: os numeros aproximam-se, depois descem um tamanho, antes de a pagina deslizar, e as etiquetas mantem o tamanho que escolheu. A revisao do Google Play recusou por isto a app de relogio da 0.9.0.
- **Wear OS: um peso, uma tensao arterial ou outro valor pode ser guardado num relogio pequeno.** O numero fica entre um botao de menos e um de mais, com o botao de guardar no fundo do ecra. Antes, o botao de guardar era uma linha fina num relogio pequeno e faltava com uma letra grande.
- **Correcoes:** num relogio Wear OS com uma letra grande, "Iniciar atividade" mostra as duas linhas, a segunda linha de um botao e mostrada inteira, o resumo de um treino ja nao parte uma etiqueta a meio de uma palavra, e a recuperacao da frequencia cardiaca, uma medicao em curso, os ecras sempre ativos e o ecra de chamada deslizam em vez de ficarem por baixo da hora. A app do telemovel nao muda.

## 0.9.0 - 2026-12-14

### English

- **Omron X2+ Connect and M2+ Connect blood pressure monitors:** add one from Home, Other devices, Add, with -P- blinking on its display. Each reading taken since then reaches Health Connect with its pulse soon after you take it, with the app closed too; the monitor's screen shows its last readings with what it flagged (an irregular pulse, movement, a loose cuff) and can save the dated readings from before. Pairing and a sync checked on an X2+ Connect.
- **Garmin sync details:** a card at the end of the watch's screen lists what the last syncs did, step by step, with no readings, dates or names, to copy into a report when a sync leaves something out.
- **A Garmin sync waits for the watch's announcement:** a sync started on the phone waits six seconds for the watch to announce a workout recorded away from the phone, and lists its files again when it does. The likely cause, not a confirmed one, of such workouts not arriving from a Fenix 6X.
- **A file a Garmin watch did not hand over** is said by the sync ("Some files not received") instead of passing unseen; it stays on the watch for the next sync.
- **Fixes:** the device screen says "Remove device" and "Rename device" for a scale or a monitor too; a long measurement text on a Wear OS watch scrolls clear of its button; the new screens are translated into every language (not yet reviewed).

### Espanol

- **Tensiometros Omron X2+ Connect y M2+ Connect:** anade uno desde la pantalla de inicio, con -P- parpadeando en su pantalla. Cada lectura tomada desde entonces llega a Health Connect con su pulso poco despues de tomarla, tambien con la app cerrada; la pantalla del tensiometro muestra sus ultimas lecturas con lo que marco (pulso irregular, movimiento, manguito flojo) y puede guardar las lecturas anteriores que tengan fecha. Emparejamiento y sincronizacion comprobados en un X2+ Connect.
- **Detalles de sincronizacion de Garmin:** una tarjeta al final de la pantalla del reloj enumera, paso a paso, lo que hicieron las ultimas sincronizaciones, sin lecturas, fechas ni nombres, para copiarlo en un informe cuando una sincronizacion se deje algo.
- **Una sincronizacion de Garmin espera el anuncio del reloj:** la sincronizacion iniciada en el telefono espera seis segundos a que el reloj anuncie un entrenamiento grabado lejos del telefono y vuelve a pedir la lista de archivos cuando lo hace. Es la causa probable, no confirmada, de que esos entrenamientos no llegaran desde un Fenix 6X.
- **Un archivo que un reloj Garmin no entrego** lo indica la sincronizacion ("Algunos archivos no se recibieron") en lugar de pasar inadvertido; sigue en el reloj para la siguiente.
- **Correcciones:** la pantalla del dispositivo dice "Quitar dispositivo" y "Renombrar dispositivo" tambien para una bascula o un tensiometro; un texto largo de una medicion en un reloj Wear OS se desplaza hasta quedar libre de su boton; las pantallas nuevas estan traducidas a todos los idiomas (aun sin revisar).

### Deutsch

- **Omron-Blutdruckmessgeraete X2+ Connect und M2+ Connect:** fuege eines ueber den Startbildschirm hinzu, waehrend -P- auf seinem Display blinkt. Jede Messung seitdem gelangt mit ihrem Puls kurz nach dem Messen zu Health Connect, auch bei geschlossener App; der Bildschirm des Messgeraets zeigt seine letzten Messungen mit dem, was es markiert hat (unregelmaessiger Puls, Bewegung, lockere Manschette), und kann die datierten Messungen von davor speichern. Kopplung und Synchronisierung an einem X2+ Connect geprueft.
- **Garmin-Synchronisierungsdetails:** eine Karte am Ende des Uhrenbildschirms listet Schritt fuer Schritt, was die letzten Synchronisierungen getan haben, ohne Messwerte, Datumsangaben oder Namen, zum Kopieren in einen Bericht, wenn eine Synchronisierung etwas auslaesst.
- **Eine Garmin-Synchronisierung wartet auf die Ankuendigung der Uhr:** eine am Telefon gestartete Synchronisierung wartet sechs Sekunden darauf, dass die Uhr ein fern vom Telefon aufgezeichnetes Training ankuendigt, und fragt die Dateiliste dann erneut ab. Die wahrscheinliche, nicht bestaetigte Ursache dafuer, dass solche Trainings von einer Fenix 6X nicht ankamen.
- **Eine Datei, die eine Garmin-Uhr nicht uebergeben hat,** nennt die Synchronisierung ("Einige Dateien nicht erhalten"), statt sie zu uebergehen; sie bleibt fuer die naechste auf der Uhr.
- **Korrekturen:** der Geraetebildschirm sagt "Geraet entfernen" und "Geraet umbenennen", auch fuer eine Waage oder ein Messgeraet; ein langer Messtext auf einer Wear-OS-Uhr scrollt ueber seine Taste hinaus; die neuen Bildschirme sind in jede Sprache uebersetzt (noch nicht geprueft).

### Italiano

- **Misuratori di pressione Omron X2+ Connect e M2+ Connect:** aggiungine uno dalla schermata iniziale, con -P- che lampeggia sul suo display. Ogni lettura effettuata da allora arriva a Health Connect con il suo battito poco dopo averla effettuata, anche con l'app chiusa; la schermata del misuratore mostra le ultime letture con cio che ha segnalato (battito irregolare, movimento, bracciale allentato) e puo salvare le letture precedenti che hanno una data. Associazione e sincronizzazione verificate su un X2+ Connect.
- **Dettagli della sincronizzazione Garmin:** una scheda in fondo alla schermata dell'orologio elenca passo per passo cosa hanno fatto le ultime sincronizzazioni, senza letture, date o nomi, da copiare in una segnalazione quando una sincronizzazione tralascia qualcosa.
- **Una sincronizzazione Garmin attende l'annuncio dell'orologio:** la sincronizzazione avviata dal telefono attende sei secondi che l'orologio annunci un allenamento registrato lontano dal telefono e, quando lo fa, richiede di nuovo l'elenco dei file. E la causa probabile, non confermata, degli allenamenti che non arrivavano da un Fenix 6X.
- **Un file che un orologio Garmin non ha consegnato** viene segnalato dalla sincronizzazione ("Alcuni file non ricevuti") invece di passare inosservato; resta sull'orologio per la prossima.
- **Correzioni:** la schermata del dispositivo dice "Rimuovi dispositivo" e "Rinomina dispositivo" anche per una bilancia o un misuratore; un testo lungo di una misurazione su un orologio Wear OS scorre oltre il suo pulsante; le nuove schermate sono tradotte in ogni lingua (non ancora revisionate).

### Eesti

- **Omroni vererohumootjad X2+ Connect ja M2+ Connect:** lisa mootja avakuvalt, kui selle ekraanil vilgub -P-. Iga parast seda voetud nait jouab koos pulsiga Health Connecti varsti parast mootmist, ka suletud rakendusega; mootja kuva naitab viimaseid naite koos sellega, mida mootja margistas (ebaregulaarne pulss, liikumine, lodev mansett), ja saab salvestada varasemad kuupaevaga naidud. Sidumine ja sunkroonimine on kontrollitud X2+ Connectiga.
- **Garmini sunkroonimise uksikasjad:** kaart kella kuva lopus loetleb samm-sammult, mida viimased sunkroonimised tegid, ilma naitude, kuupaevade ja nimedeta, et need veateatesse kopeerida, kui sunkroonimine midagi valja jatab.
- **Garmini sunkroonimine ootab kella teadet:** telefonist kaivitatud sunkroonimine ootab kuus sekundit, et kell teataks telefonist eemal salvestatud treeningust, ja kusib siis faililoendit uuesti. See on toenaoline, kuid kinnitamata pohjus, miks sellised treeningud Fenix 6X-ist kohale ei joudnud.
- **Faili, mida Garmini kell ule ei andnud,** nimetab sunkroonimine ("Monda faili ei saadud katte"), selle asemel et see markamatult mooda lasta; fail jaab kella jargmiseks korraks.
- **Parandused:** seadme kuva utleb "Eemalda seade" ja "Nimeta seade umber" ka kaalu voi mootja puhul; Wear OS-i kellal saab pika mootmisteksti nupu tagant valja kerida; uued kuvad on tolgitud koigisse keeltesse (veel ule vaatamata).

### Portugues

- **Medidores de tensao arterial Omron X2+ Connect e M2+ Connect:** adicione um a partir do ecra inicial, com -P- a piscar no visor do medidor. Cada leitura feita desde entao chega ao Health Connect com a pulsacao pouco depois de a fazer, mesmo com a app fechada; o ecra do medidor mostra as ultimas leituras com o que ele assinalou (pulsacao irregular, movimento, bracadeira larga) e pode guardar as leituras anteriores que tenham data. Emparelhamento e sincronizacao verificados num X2+ Connect.
- **Detalhes da sincronizacao Garmin:** um cartao no fim do ecra do relogio lista, passo a passo, o que as ultimas sincronizacoes fizeram, sem leituras, datas ou nomes, para copiar para um relatorio quando uma sincronizacao deixar algo de fora.
- **Uma sincronizacao Garmin espera pelo anuncio do relogio:** a sincronizacao iniciada no telefone espera seis segundos que o relogio anuncie um treino gravado longe do telefone e volta a pedir a lista de ficheiros quando o faz. E a causa provavel, nao confirmada, de esses treinos nao chegarem de um Fenix 6X.
- **Um ficheiro que um relogio Garmin nao entregou** e indicado pela sincronizacao ("Alguns ficheiros nao foram recebidos") em vez de passar despercebido; fica no relogio para a proxima.
- **Correcoes:** o ecra do dispositivo diz "Remover dispositivo" e "Mudar o nome do dispositivo" tambem para uma balanca ou um medidor; um texto longo de uma medicao num relogio Wear OS desliza para fora do botao; os novos ecras estao traduzidos em todos os idiomas (ainda por rever).

## 0.8.1 - 2026-12-13

### English

- **Fixes:** on a Wear OS watch, a setting changed on the watch or from the phone, such as the heart rate or HRV source, the step goal or the units, shows at once again. Since 0.5.0 it was saved and used for recording, but a while after the app started the watch kept showing the old value on its screens, its tile and the step goal complication until the app restarted.

### Espanol

- **Correcciones:** en un reloj Wear OS, un ajuste cambiado en el reloj o desde el telefono, como la fuente del pulso o de la VFC, el objetivo de pasos o las unidades, vuelve a verse al momento. Desde la 0.5.0 se guardaba y se usaba al registrar, pero un rato despues de abrir la app el reloj seguia mostrando el valor anterior hasta reiniciar la app.

### Deutsch

- **Korrekturen:** auf einer Wear-OS-Uhr ist eine Einstellung, die auf der Uhr oder vom Telefon aus geaendert wird, etwa die Quelle fuer Puls oder HRV, das Schrittziel oder die Einheiten, wieder sofort zu sehen. Seit 0.5.0 wurde sie gespeichert und beim Aufzeichnen genutzt, aber eine Weile nach dem Start der App zeigte die Uhr den alten Wert, bis die App neu startete.

### Italiano

- **Correzioni:** su un orologio Wear OS, un'impostazione cambiata sull'orologio o dal telefono, come la fonte del battito o dell'HRV, l'obiettivo di passi o le unita, si vede di nuovo subito. Dalla 0.5.0 veniva salvata e usata per la registrazione, ma poco dopo l'avvio dell'app l'orologio mostrava il valore precedente fino al riavvio dell'app.

### Eesti

- **Parandused:** Wear OS-i kellal on kellal voi telefonist muudetud seade, nagu pulsi voi HRV allikas, sammueesmark voi uhikud, jalle kohe naha. Alates versioonist 0.5.0 see salvestati ja seda kasutati salvestamisel, kuid moni aeg parast rakenduse kaivitamist naitas kell vana vaartust, kuni rakendus uuesti kaivitati.

### Portugues

- **Correcoes:** num relogio Wear OS, uma definicao alterada no relogio ou a partir do telefone, como a fonte da pulsacao ou da VFC, o objetivo de passos ou as unidades, volta a ver-se de imediato. Desde a 0.5.0 era guardada e usada no registo, mas pouco depois de abrir a app o relogio continuava a mostrar o valor anterior ate reiniciar a app.

## 0.8.0 - 2026-12-13

### English

- **Workout goals on a Wear OS watch:** before the start, set a time, a distance, a distance in a time, energy, intervals or staying in heart rate zone 2 or 3. The watch shows the progress, buzzes when the goal is reached, and Health Connect gets "Goal 30 min, reached" in the session's notes.
- **Large numerals** fill the screen during a workout.
- **Rowing machine, elliptical and stepper:** the sport analysis counts the strokes or steps of each minute. **Strength training:** it finds the sets and repetitions. Both reach Health Connect as segments, not yet tried on a watch.
- **Skin temperature all day** on a Pixel Watch, off by default, for the new Skin temp now card; only the nights reach the phone.
- **Ride detection:** a ride the watch started ends when you walk off the bike, and one the wrist's movement backs is offered after three minutes.
- **Garmin notifications** keep arriving after the phone's Bluetooth is turned off and on, and a notification is sent over the next link when one fails.
- **A Garmin workout OpenWatch cannot read** is kept on the phone for 30 days and tried again at each sync, and the sync says so, instead of being dropped.
- **Fixes:** a Wear OS sync without the sleep permission writes everything else; with "Write the watch's sleep beside other apps" off, another app's night replaces the watch's estimate; the new screens are translated into every language (not yet reviewed).

### Espanol

- **Objetivos de entrenamiento en un reloj Wear OS:** antes de empezar, fija un tiempo, una distancia, una distancia en un tiempo, energia, intervalos o mantenerte en la zona de frecuencia cardiaca 2 o 3. El reloj muestra el progreso, vibra al alcanzar el objetivo y Health Connect recibe "Goal 30 min, reached" en las notas de la sesion.
- **Cifras grandes** llenan la pantalla durante un entrenamiento.
- **Maquina de remo, eliptica y escaladora:** el analisis deportivo cuenta las paladas o los pasos de cada minuto. **Entrenamiento de fuerza:** encuentra las series y las repeticiones. Ambos llegan a Health Connect como segmentos, aun sin probar en un reloj.
- **Temperatura de la piel todo el dia** en un Pixel Watch, desactivada por defecto, para la nueva tarjeta de temperatura de la piel actual; solo las noches llegan al telefono.
- **Deteccion de paseos en bici:** un paseo que el reloj inicio termina cuando te bajas de la bici y echas a andar, y uno que respalda el movimiento de la muneca se propone a los tres minutos.
- **Las notificaciones de Garmin** siguen llegando despues de apagar y encender el Bluetooth del telefono, y una notificacion que falla se envia por la siguiente conexion.
- **Un entrenamiento de Garmin que OpenWatch no puede leer** se guarda en el telefono 30 dias y se reintenta en cada sincronizacion, que lo indica, en lugar de perderse.
- **Correcciones:** una sincronizacion de Wear OS sin el permiso de sueno escribe todo lo demas; con "Escribir el sueno del reloj junto al de otras apps" desactivado, la noche de otra app sustituye a la estimacion del reloj; las pantallas nuevas estan traducidas a todos los idiomas (aun sin revisar).

### Deutsch

- **Trainingsziele auf einer Wear-OS-Uhr:** vor dem Start eine Zeit, eine Strecke, eine Strecke in einer Zeit, Energie, Intervalle oder das Halten von Herzfrequenzzone 2 oder 3 setzen. Die Uhr zeigt den Fortschritt, vibriert beim Erreichen des Ziels, und Health Connect erhaelt "Goal 30 min, reached" in den Notizen der Einheit.
- **Grosse Ziffern** fuellen den Bildschirm waehrend eines Trainings.
- **Rudergeraet, Crosstrainer und Stepper:** die Sportanalyse zaehlt die Zuege oder Schritte jeder Minute. **Krafttraining:** sie findet die Saetze und Wiederholungen. Beides gelangt als Segmente zu Health Connect, noch auf keiner Uhr erprobt.
- **Hauttemperatur den ganzen Tag** auf einer Pixel Watch, standardmaessig aus, fuer die neue Karte mit der aktuellen Hauttemperatur; nur die Naechte gehen ans Telefon.
- **Radfahrterkennung:** eine von der Uhr gestartete Radfahrt endet, wenn du vom Rad steigst und gehst, und eine, die die Bewegung des Handgelenks stuetzt, wird nach drei Minuten angeboten.
- **Garmin-Benachrichtigungen** kommen weiter an, nachdem das Bluetooth des Telefons aus- und wieder eingeschaltet wurde, und eine fehlgeschlagene Benachrichtigung geht ueber die naechste Verbindung.
- **Ein Garmin-Training, das OpenWatch nicht lesen kann,** bleibt 30 Tage auf dem Telefon, wird bei jeder Synchronisierung erneut versucht und von ihr genannt, statt verloren zu gehen.
- **Korrekturen:** eine Wear-OS-Synchronisierung ohne die Schlafberechtigung schreibt alles andere; mit ausgeschaltetem "Schlaf der Uhr neben anderen Apps schreiben" ersetzt die Nacht einer anderen App die Schaetzung der Uhr; die neuen Bildschirme sind in jede Sprache uebersetzt (noch nicht geprueft).

### Italiano

- **Obiettivi di allenamento su un orologio Wear OS:** prima dell'inizio, imposta un tempo, una distanza, una distanza in un tempo, l'energia, gli intervalli o il restare nella zona di frequenza cardiaca 2 o 3. L'orologio mostra l'avanzamento, vibra quando l'obiettivo e raggiunto e Health Connect riceve "Goal 30 min, reached" nelle note della sessione.
- **Cifre grandi** riempiono lo schermo durante un allenamento.
- **Vogatore, ellittica e stepper:** l'analisi sportiva conta le remate o i passi di ogni minuto. **Allenamento di forza:** trova le serie e le ripetizioni. Entrambi arrivano a Health Connect come segmenti, non ancora provati su un orologio.
- **Temperatura cutanea tutto il giorno** su un Pixel Watch, disattivata per impostazione predefinita, per la nuova scheda della temperatura cutanea attuale; solo le notti arrivano al telefono.
- **Rilevamento dei giri in bici:** un giro avviato dall'orologio finisce quando scendi dalla bici e cammini, e uno confermato dal movimento del polso viene proposto dopo tre minuti.
- **Le notifiche Garmin** continuano ad arrivare dopo aver spento e riacceso il Bluetooth del telefono, e una notifica non riuscita passa dalla connessione successiva.
- **Un allenamento Garmin che OpenWatch non riesce a leggere** resta sul telefono per 30 giorni e viene riprovato a ogni sincronizzazione, che lo segnala, invece di andare perso.
- **Correzioni:** una sincronizzazione Wear OS senza il permesso del sonno scrive tutto il resto; con "Scrivi il sonno dell'orologio accanto alle altre app" disattivato, la notte di un'altra app sostituisce la stima dell'orologio; le nuove schermate sono tradotte in ogni lingua (non ancora revisionate).

### Eesti

- **Treeningueesmargid Wear OS-i kellal:** enne algust maara aeg, distants, distants ajas, energia, intervallid voi pulsitsoonis 2 voi 3 puusimine. Kell naitab edenemist, vabiseb eesmargi saavutamisel ja Health Connect saab sessiooni markmetesse "Goal 30 min, reached".
- **Suured numbrid** taidavad treeningu ajal ekraani.
- **Soudeergomeeter, elliptiline trenazoor ja stepper:** spordianaluus loeb iga minuti tommed voi sammud. **Joutreening:** see leiab seeriad ja kordused. Molemad joudavad Health Connecti segmentidena, veel uhelgi kellal proovimata.
- **Nahatemperatuur kogu paeva** Pixel Watchil, vaikimisi valjas, uue praeguse nahatemperatuuri kaardi jaoks; telefoni joudavad ainult ood.
- **Rattasoidu tuvastus:** kella alustatud rattasoit lopeb, kui astud rattalt maha ja kond, ning soit, mida randme liikumine toetab, pakutakse valja kolme minuti parast.
- **Garmini teavitused** saabuvad edasi ka parast telefoni Bluetoothi valja- ja sisselulitamist ning ebaonnestunud teavitus saadetakse jargmise uhenduse kaudu.
- **Garmini treening, mida OpenWatch lugeda ei suuda,** jaab telefoni 30 paevaks, seda proovitakse igal sunkroonimisel uuesti ja sunkroonimine utleb seda, selle asemel et see kaoks.
- **Parandused:** Wear OS-i sunkroonimine ilma uneloata kirjutab koik muu; kui "Kirjuta kella uni teiste rakenduste korvale" on valjas, asendab teise rakenduse oo kella hinnangu; uued ekraanid on tolgitud igasse keelde (veel ule vaatamata).

### Portugues

- **Objetivos de treino num relogio Wear OS:** antes de comecar, defina um tempo, uma distancia, uma distancia num tempo, energia, intervalos ou manter-se na zona de frequencia cardiaca 2 ou 3. O relogio mostra o progresso, vibra quando o objetivo e atingido e o Health Connect recebe "Goal 30 min, reached" nas notas da sessao.
- **Numeros grandes** enchem o ecra durante um treino.
- **Maquina de remo, eliptica e stepper:** a analise desportiva conta as remadas ou os passos de cada minuto. **Treino de forca:** encontra as series e as repeticoes. Ambos chegam ao Health Connect como segmentos, ainda nao testados num relogio.
- **Temperatura da pele todo o dia** num Pixel Watch, desativada por predefinicao, para o novo cartao da temperatura da pele atual; so as noites chegam ao telemovel.
- **Detecao de passeios de bicicleta:** um passeio que o relogio iniciou termina quando desce da bicicleta e caminha, e um que o movimento do pulso confirma e proposto apos tres minutos.
- **As notificacoes da Garmin** continuam a chegar depois de desligar e ligar o Bluetooth do telemovel, e uma notificacao que falha segue pela ligacao seguinte.
- **Um treino da Garmin que o OpenWatch nao consegue ler** fica no telemovel durante 30 dias e e tentado de novo a cada sincronizacao, que o indica, em vez de se perder.
- **Correcoes:** uma sincronizacao Wear OS sem a permissao de sono escreve tudo o resto; com "Gravar o sono do relogio ao lado do de outras apps" desativado, a noite de outra app substitui a estimativa do relogio; os novos ecras estao traduzidos em todos os idiomas (ainda nao revistos).

## 0.7.0 - 2026-12-06

### English

- **Pool swims on a Wear OS watch,** with the water lock on: the watch finds each length, its stroke and its strokes, and Pool length (25 or 50 m) gives the distance. Health Connect gets the lengths and laps, and notes such as "40 lengths, 1000 m, 720 strokes, SWOLF 45".
- **Water lock:** hold a watch button for 1.5 seconds during a workout to lock or unlock the screen; a short press turns the page. Not on a Pixel Watch, which has no button the app can read.
- **Sport analysis:** after a run the watch works out cadence, step time variation, estimated ground contact and flight time, impact, arm swing, forearm angle and the two feet's difference. OpenVitals 2.20.0 shows them on the run's detail.
- **A run's analysis** in its Health Connect notes: cadence, stride, estimated power, best kilometre, halves and aerobic decoupling.
- **Start workouts by itself:** a detected walk, run or ride is recorded without asking and ends by itself after five minutes stopped. Off by default.
- **Move reminder** after 50 minutes of sitting by day, on by default.
- **Skin temperature tile and complication** with last night's variation against your baseline.
- **Sweat loss** for a run or a walk where the Samsung Health Platform offers it, off by default and not yet tried on a watch.
- **Garmin altitudes** corrected with the elevation tiles imported in OpenVitals, while its altitude correction is on.
- **At night:** SpO2 every five minutes while you sleep still, a switch for night HRV, and a note in Health Connect on what the watch recorded behind the sleep estimate.
- **Settings in pages** on the watch; the phone groups its settings into areas with info buttons and shows the settings the watch describes, so a new watch setting needs no phone update.
- **Sleep is found more reliably:** a Samsung watch's late heart rate fills its minute, the platform's movement is read while the watch sleeps, the detection waits for a settled pulse and ignores a desk and a look at the phone, a sparse night falls back on the heart rate, and a OnePlus Watch 2R reads sensors that keep more readings.
- **Workout detection reads the arm's swing** on a Samsung watch, finds rides more surely and offers a pool swim.
- **Heart rate zones** use the resting heart rate measured at night when none is entered, so workouts get a VO2max and a training load.
- **Every screen in every language;** the new translations are not reviewed yet.
- **Fixes:** OpenVitals from Google Play is trusted without waiting for approval; a Garmin hydration widget keeps its own container sizes unless OpenVitals chose them; a workout stopped from another app measures its heart rate recovery; a chosen source comes back after the charger.

### Espanol

- **Natacion en piscina en un reloj Wear OS,** con el bloqueo de agua activado: el reloj detecta cada largo, su estilo y sus brazadas, y la Longitud de la piscina (25 o 50 m) da la distancia. Health Connect recibe los largos y las vueltas, y notas como "40 lengths, 1000 m, 720 strokes, SWOLF 45".
- **Bloqueo de agua:** durante un entrenamiento, manten pulsado un boton del reloj 1,5 segundos para bloquear o desbloquear la pantalla; una pulsacion corta cambia de pagina. No en un Pixel Watch, que no tiene ningun boton que la app pueda leer.
- **Analisis deportivo:** tras una carrera el reloj calcula la cadencia, la variabilidad del tiempo de paso, el contacto con el suelo y el tiempo de vuelo estimados, el impacto, el balanceo del brazo, el angulo del antebrazo y la diferencia entre los dos pies. OpenVitals 2.20.0 los muestra en el detalle de la carrera.
- **El analisis de una carrera** en sus notas de Health Connect: cadencia, zancada, potencia estimada, mejor kilometro, las dos mitades y el desacoplamiento aerobico.
- **Iniciar entrenamientos automaticamente:** una caminata, una carrera o un paseo en bici detectados se graban sin preguntar y terminan solos tras cinco minutos parado. Desactivado por defecto.
- **Recordatorio para moverse** tras 50 minutos sentado durante el dia, activado por defecto.
- **Tarjeta y complicacion de temperatura de la piel** con la variacion de anoche frente a tu referencia.
- **Perdida de sudor** en una carrera o una caminata donde la Samsung Health Platform la ofrece, desactivada por defecto y aun sin probar en un reloj.
- **Altitudes de Garmin** corregidas con las teselas de elevacion importadas en OpenVitals, mientras su correccion de altitud esta activada.
- **Por la noche:** SpO2 cada cinco minutos mientras duermes quieto, un interruptor para la VFC nocturna y una nota en Health Connect sobre lo que el reloj registro detras de la estimacion del sueno.
- **Ajustes en paginas** en el reloj; el telefono agrupa sus ajustes en areas con botones de informacion y muestra los ajustes que describe el reloj, asi un ajuste nuevo del reloj no necesita actualizar el telefono.
- **El sueno se detecta con mas fiabilidad:** la frecuencia cardiaca que un reloj Samsung entrega tarde rellena su minuto, el movimiento de la plataforma se lee mientras el reloj duerme, la deteccion espera a un pulso estable y ya no se deja enganar por un escritorio ni por una mirada al telefono, una noche con pocos datos recurre a la frecuencia cardiaca, y un OnePlus Watch 2R lee sensores que guardan mas lecturas.
- **La deteccion de entrenamientos lee el balanceo del brazo** en un reloj Samsung, reconoce los paseos en bici con mas seguridad y propone natacion en piscina.
- **Las zonas de frecuencia cardiaca** usan la frecuencia cardiaca en reposo medida por la noche cuando no hay ninguna introducida, asi los entrenamientos obtienen un VO2max y una carga de entrenamiento.
- **Todas las pantallas en todos los idiomas;** las traducciones nuevas aun no estan revisadas.
- **Correcciones:** OpenVitals instalado desde Google Play es de confianza sin esperar aprobacion; el widget de hidratacion de Garmin conserva sus propios tamanos de recipiente salvo que OpenVitals los haya elegido; un entrenamiento detenido desde otra app mide su recuperacion de la frecuencia cardiaca; una fuente elegida vuelve a usarse despues de cargar el reloj.

### Deutsch

- **Schwimmen im Becken auf einer Wear-OS-Uhr,** mit eingeschalteter Wassersperre: die Uhr erkennt jede Bahn, ihre Lage und ihre Zuege, und die Beckenlaenge (25 oder 50 m) ergibt die Strecke. Health Connect erhaelt die Bahnen und Runden sowie Notizen wie "40 lengths, 1000 m, 720 strokes, SWOLF 45".
- **Wassersperre:** waehrend eines Trainings eine Taste der Uhr 1,5 Sekunden halten, um den Bildschirm zu sperren oder zu entsperren; ein kurzer Druck blaettert weiter. Nicht auf einer Pixel Watch, die keine Taste hat, die die App lesen kann.
- **Sportanalyse:** nach einem Lauf berechnet die Uhr Kadenz, Variabilitaet der Schrittzeit, geschaetzte Bodenkontakt- und Flugzeit, Aufprall, Armschwung, Unterarmwinkel und den Unterschied zwischen beiden Fuessen. OpenVitals 2.20.0 zeigt sie in den Details des Laufs.
- **Die Analyse eines Laufs** in seinen Notizen in Health Connect: Kadenz, Schrittlaenge, geschaetzte Leistung, schnellster Kilometer, beide Haelften im Vergleich und aerobe Entkopplung.
- **Trainings selbst starten:** ein erkannter Spaziergang, Lauf oder eine erkannte Radfahrt wird ohne Nachfrage aufgezeichnet und endet nach fuenf Minuten Stillstand von selbst. Standardmaessig aus.
- **Bewegungserinnerung** nach 50 Minuten Sitzen am Tag, standardmaessig an.
- **Kachel und Komplikation fuer die Hauttemperatur** mit der Abweichung der letzten Nacht von deinem Ausgangswert.
- **Schweissverlust** fuer einen Lauf oder Spaziergang, wo die Samsung Health Platform ihn anbietet, standardmaessig aus und noch auf keiner Uhr erprobt.
- **Garmin-Hoehen** mit den in OpenVitals importierten Hoehenkacheln korrigiert, solange dessen Hoehenkorrektur an ist.
- **In der Nacht:** SpO2 alle fuenf Minuten, solange du ruhig schlaefst, ein Schalter fuer HRV in der Nacht und eine Notiz in Health Connect dazu, was die Uhr hinter der Schlafschaetzung aufgezeichnet hat.
- **Einstellungen in Seiten** auf der Uhr; das Telefon ordnet seine Einstellungen in Bereiche mit Info-Schaltflaechen und zeigt die Einstellungen, die die Uhr beschreibt, sodass eine neue Uhreneinstellung kein Telefon-Update braucht.
- **Schlaf wird zuverlaessiger erkannt:** ein verspaeteter Puls einer Samsung-Uhr fuellt seine Minute, die Bewegung der Plattform wird gelesen, waehrend die Uhr schlaeft, die Erkennung wartet auf einen ruhigen Puls und laesst sich weder vom Schreibtisch noch von einem Blick aufs Telefon taeuschen, eine Nacht mit duennen Daten greift auf die Herzfrequenz zurueck, und eine OnePlus Watch 2R liest Sensoren, die mehr Messwerte behalten.
- **Die Trainingserkennung liest den Armschwung** auf einer Samsung-Uhr, erkennt Radfahrten sicherer und bietet Schwimmen im Becken an.
- **Herzfrequenzzonen** nutzen die nachts gemessene Ruheherzfrequenz, wenn keine eingetragen ist, sodass Trainings eine VO2max und eine Trainingslast erhalten.
- **Jeder Bildschirm in jeder Sprache;** die neuen Uebersetzungen sind noch nicht geprueft.
- **Korrekturen:** OpenVitals aus Google Play gilt ohne Freigabe als vertrauenswuerdig; Garmins Trink-Widget behaelt seine eigenen Behaeltergroessen, ausser OpenVitals hat sie gewaehlt; ein aus einer anderen App beendetes Training misst seine Herzfrequenzerholung; eine gewaehlte Quelle wird nach dem Laden wieder genutzt.

### Italiano

- **Nuoto in piscina su un orologio Wear OS,** con il blocco acqua attivo: l'orologio riconosce ogni vasca, il suo stile e le sue bracciate, e la Lunghezza della vasca (25 o 50 m) da la distanza. Health Connect riceve le vasche e i giri, e note come "40 lengths, 1000 m, 720 strokes, SWOLF 45".
- **Blocco acqua:** durante un allenamento tieni premuto un tasto dell'orologio per 1,5 secondi per bloccare o sbloccare lo schermo; una pressione breve cambia pagina. Non su un Pixel Watch, che non ha tasti che l'app possa leggere.
- **Analisi sportiva:** dopo una corsa l'orologio calcola cadenza, variabilita del tempo del passo, contatto al suolo e tempo di volo stimati, impatto, oscillazione del braccio, angolo dell'avambraccio e la differenza tra i due piedi. OpenVitals 2.20.0 li mostra nel dettaglio della corsa.
- **L'analisi di una corsa** nelle sue note di Health Connect: cadenza, falcata, potenza stimata, miglior chilometro, prima e seconda meta e disaccoppiamento aerobico.
- **Avvia gli allenamenti da solo:** una camminata, una corsa o un giro in bici rilevati vengono registrati senza chiedere e finiscono da soli dopo cinque minuti di sosta. Disattivato per impostazione predefinita.
- **Promemoria movimento** dopo 50 minuti seduti durante il giorno, attivo per impostazione predefinita.
- **Riquadro e complicazione della temperatura cutanea** con la variazione della notte scorsa rispetto al tuo riferimento.
- **Perdita di sudore** per una corsa o una camminata dove la Samsung Health Platform la offre, disattivata per impostazione predefinita e non ancora provata su un orologio.
- **Altitudini Garmin** corrette con i riquadri di elevazione importati in OpenVitals, finche la sua correzione dell'altitudine e attiva.
- **Di notte:** SpO2 ogni cinque minuti mentre dormi immobile, un interruttore per l'HRV notturna e una nota in Health Connect su cio che l'orologio ha registrato dietro la stima del sonno.
- **Impostazioni in pagine** sull'orologio; il telefono raggruppa le sue impostazioni in aree con pulsanti informativi e mostra le impostazioni che l'orologio descrive, cosi una nuova impostazione dell'orologio non richiede un aggiornamento del telefono.
- **Il sonno viene rilevato in modo piu affidabile:** la frequenza cardiaca in ritardo di un orologio Samsung riempie il suo minuto, il movimento della piattaforma viene letto mentre l'orologio dorme, il rilevamento aspetta un battito stabilizzato e non si lascia ingannare da una scrivania o da uno sguardo al telefono, una notte con pochi dati ripiega sulla frequenza cardiaca, e un OnePlus Watch 2R legge sensori che conservano piu letture.
- **Il rilevamento degli allenamenti legge l'oscillazione del braccio** su un orologio Samsung, riconosce i giri in bici con piu sicurezza e propone il nuoto in piscina.
- **Le zone di frequenza cardiaca** usano la frequenza cardiaca a riposo misurata di notte quando non ne e inserita una, cosi gli allenamenti ottengono un VO2max e un carico di allenamento.
- **Ogni schermata in ogni lingua;** le nuove traduzioni non sono ancora state revisionate.
- **Correzioni:** OpenVitals installato da Google Play e considerato attendibile senza attendere l'approvazione; il widget idratazione di Garmin mantiene le proprie dimensioni dei contenitori, a meno che non le abbia scelte OpenVitals; un allenamento fermato da un'altra app misura il recupero della frequenza cardiaca; una sorgente scelta torna in uso dopo la ricarica.

### Eesti

- **Basseiniujumine Wear OS-i kellal,** sisselulitatud veelukuga: kell leiab iga basseinipikkuse, selle ujumisviisi ja tommed, ning Basseini pikkus (25 voi 50 m) annab distantsi. Health Connect saab basseinipikkused ja ringid ning markmed nagu "40 lengths, 1000 m, 720 strokes, SWOLF 45".
- **Veelukk:** hoia treeningu ajal kella nuppu 1,5 sekundit all, et ekraan lukustada voi avada; luhike vajutus poorab lehte. Pole saadaval Pixel Watchil, millel pole nuppu, mida rakendus saaks lugeda.
- **Spordianaluus:** parast jooksu arvutab kell sammusageduse, sammuaja varieeruvuse, hinnangulise maakontakti ja lennuaja, loogi, kae ootsumise, kasivarre nurga ja kahe jala erinevuse. OpenVitals 2.20.0 naitab neid jooksu detailvaates.
- **Jooksu analuus** selle Health Connecti markmetes: sammusagedus, sammupikkus, hinnanguline voimsus, parim kilomeeter, poolte vordlus ja aeroobne lahknemine.
- **Alustab treeninguid ise:** tuvastatud kond, jooks voi rattasoit salvestatakse kusimata ja lopeb ise parast viit minutit seismist. Vaikimisi valjas.
- **Liikumise meeldetuletus** parast 50 minutit paevast istumist, vaikimisi sees.
- **Nahatemperatuuri paan ja tusistus** eelmise oo muutusega sinu lahtetaseme suhtes.
- **Higikadu** jooksul voi konnil, kus Samsung Health Platform seda pakub, vaikimisi valjas ja veel uhelgi kellal proovimata.
- **Garmini korgused** parandatakse OpenVitalsisse imporditud korguspaanidega, kui selle korguse parandus on sees.
- **Oosel:** SpO2 iga viie minuti jarel, kui magad liikumatult, luliti oise HRV jaoks ja markus Health Connectis selle kohta, mida kell une hinnangu taga salvestas.
- **Seaded lehtedena** kellal; telefon ruhmitab oma seaded infonuppudega aladeks ja naitab seadeid, mida kell ise kirjeldab, nii et uus kellaseade ei vaja telefoni uuendust.
- **Und tuvastatakse usaldusvaarsemalt:** Samsungi kella hilja saabunud pulss taidab oma minuti, platvormi liikumist loetakse ka siis, kui kell magab, tuvastus ootab rahunenud pulssi ega lase end eksitada kirjutuslauast ega pilgust telefonile, horedate andmetega oo toetub pulsile ning OnePlus Watch 2R loeb andureid, mis hoiavad rohkem mootmisi.
- **Treeningu tuvastus loeb kae ootsumist** Samsungi kellal, leiab rattasoidud kindlamalt ja pakub basseiniujumist.
- **Pulsitsoonid** kasutavad oosel moodetud puhkeoleku pulssi, kui seda pole sisestatud, nii et treeningud saavad VO2max-i ja treeningukoormuse.
- **Iga ekraan igas keeles;** uusi tolkeid pole veel ule vaadatud.
- **Parandused:** Google Playst paigaldatud OpenVitalsit usaldatakse heakskiitu ootamata; Garmini joomisvidin hoiab oma anumate suurusi, kui OpenVitals neid pole valinud; teisest rakendusest lopetatud treening moodab oma pulsi taastumise; valitud allikas voetakse parast laadimist uuesti kasutusele.

### Portugues

- **Natacao em piscina num relogio Wear OS,** com o bloqueio de agua ativado: o relogio deteta cada comprimento, o seu estilo e as suas bracadas, e o Comprimento da piscina (25 ou 50 m) da a distancia. O Health Connect recebe os comprimentos e as voltas, e notas como "40 lengths, 1000 m, 720 strokes, SWOLF 45".
- **Bloqueio de agua:** durante um treino, mantenha premido um botao do relogio durante 1,5 segundos para bloquear ou desbloquear o ecra; premir brevemente muda de pagina. Nao num Pixel Watch, que nao tem nenhum botao que a app consiga ler.
- **Analise desportiva:** depois de uma corrida o relogio calcula a cadencia, a variabilidade do tempo de passo, o contacto com o solo e o tempo de voo estimados, o impacto, o balanco do braco, o angulo do antebraco e a diferenca entre os dois pes. O OpenVitals 2.20.0 mostra-os no detalhe da corrida.
- **A analise de uma corrida** nas suas notas do Health Connect: cadencia, passada, potencia estimada, melhor quilometro, as duas metades e o desacoplamento aerobio.
- **Iniciar treinos automaticamente:** uma caminhada, uma corrida ou um passeio de bicicleta detetados sao gravados sem perguntar e terminam sozinhos apos cinco minutos parado. Desativado por predefinicao.
- **Lembrete para se mexer** apos 50 minutos sentado durante o dia, ativado por predefinicao.
- **Mosaico e complicacao de temperatura da pele** com a variacao da noite passada face a sua referencia.
- **Perda de suor** numa corrida ou caminhada onde a Samsung Health Platform a oferece, desativada por predefinicao e ainda nao testada num relogio.
- **Altitudes da Garmin** corrigidas com os mosaicos de elevacao importados no OpenVitals, enquanto a sua correcao de altitude estiver ativada.
- **A noite:** SpO2 a cada cinco minutos enquanto dorme imovel, um interruptor para a VFC noturna e uma nota no Health Connect sobre o que o relogio registou por tras da estimativa do sono.
- **Definicoes em paginas** no relogio; o telemovel agrupa as suas definicoes em areas com botoes de informacao e mostra as definicoes que o relogio descreve, pelo que uma nova definicao do relogio nao precisa de uma atualizacao do telemovel.
- **O sono e detetado de forma mais fiavel:** a frequencia cardiaca que um relogio Samsung entrega tarde preenche o seu minuto, o movimento da plataforma e lido enquanto o relogio dorme, a detecao espera por um pulso estabilizado e nao se deixa enganar por uma secretaria nem por um olhar para o telemovel, uma noite com poucos dados recorre a frequencia cardiaca, e um OnePlus Watch 2R le sensores que guardam mais leituras.
- **A detecao de treinos le o balanco do braco** num relogio Samsung, reconhece passeios de bicicleta com mais seguranca e propoe natacao em piscina.
- **As zonas de frequencia cardiaca** usam a frequencia cardiaca em repouso medida a noite quando nenhuma foi introduzida, pelo que os treinos obtem um VO2max e uma carga de treino.
- **Todos os ecras em todos os idiomas;** as novas traducoes ainda nao foram revistas.
- **Correcoes:** o OpenVitals instalado a partir do Google Play e considerado fiavel sem esperar por aprovacao; o widget de hidratacao da Garmin mantem os seus proprios tamanhos de recipiente, exceto se o OpenVitals os tiver escolhido; um treino parado a partir de outra app mede a sua recuperacao da frequencia cardiaca; uma fonte escolhida volta a ser usada depois de carregar o relogio.

## 0.6.0 - 2026-12-02

### English

- **Phone notifications on a Wear OS watch:** a switch per watch sends it the notifications of the apps you chose; dismiss, press a button or reply from the wrist. A ringing call rings as a call, with answer and decline.
- **Round screens:** every list on the watch leaves room at its top and bottom, so no button rests cut off at the edge, and a measurement's start, result and refusal scroll.
- **ECG and body composition on a Samsung watch,** as spot measurements where the watch offers them. New and not yet tried on many watches; not medical.
- **Skin temperature at night on a Pixel Watch,** and a night's skin temperature now counts only the time asleep.
- **Workouts from another app:** OpenVitals can start, pause and stop a workout on the watch and gets its summary.
- **Daily goals** for steps, active energy and water, set on the watch's card on the phone.
- **Units in Settings:** system, metric or imperial; OpenVitals' choice decides while it is connected.
- **Garmin's hydration widget:** each drink goes to Health Connect.
- **Watch settings in plain words,** grouped, with a guide in the documentation. The new lines are in English and German for now.
- **A watch's hardware report,** on the watch and on the phone, to share with an issue.
- **Auto-pause** for every sport with a route, and a ride is offered when the watch notices one.
- **Fixes:** a value logged on the watch no longer stops the syncs after it; late step readings (OnePlus Watch 2R) are no longer lost; a OnePlus Watch is offered for pairing; the Samsung sources recover after the platform restarts; a tapped Resume no longer pauses again at once; Cyrillic calendar titles reach a Garmin watch.

### Espanol

- **Notificaciones del telefono en un reloj Wear OS:** un interruptor por reloj le envia las notificaciones de las apps que elijas; descartalas, pulsa un boton o responde desde la muneca. Una llamada suena como llamada, con responder y rechazar.
- **Pantallas redondas:** cada lista del reloj deja espacio arriba y abajo, asi ningun boton queda cortado en el borde, y el inicio, el resultado y el rechazo de una medicion se desplazan.
- **ECG y composicion corporal en un reloj Samsung,** como mediciones puntuales donde el reloj las ofrece. Es nuevo y aun poco probado; no es una medicion medica.
- **Temperatura de la piel por la noche en un Pixel Watch,** y la de una noche cuenta ahora solo el tiempo dormido.
- **Entrenamientos desde otra app:** OpenVitals puede iniciar, pausar y detener un entrenamiento en el reloj y recibe su resumen.
- **Objetivos diarios** de pasos, energia activa y agua, fijados en la tarjeta del reloj en el telefono.
- **Unidades en Ajustes:** sistema, metrico o imperial; decide OpenVitals mientras esta conectado.
- **Widget de hidratacion de Garmin:** cada bebida va a Health Connect.
- **Ajustes del reloj en palabras llanas,** agrupados, con una guia en la documentacion. Las lineas nuevas estan por ahora en ingles y aleman.
- **Informe de hardware del reloj,** en el reloj y en el telefono, para compartirlo con una incidencia.
- **Pausa automatica** en todos los deportes con ruta, y el reloj propone registrar un paseo en bici cuando lo detecta.
- **Correcciones:** un valor registrado en el reloj ya no detiene las sincronizaciones siguientes; ya no se pierden los pasos que llegan tarde (OnePlus Watch 2R); un OnePlus Watch aparece para emparejar; las fuentes de Samsung se recuperan cuando la plataforma se reinicia; pulsar Reanudar ya no vuelve a pausar al instante; los titulos de calendario en cirilico llegan a un reloj Garmin.

### Deutsch

- **Benachrichtigungen des Telefons auf einer Wear-OS-Uhr:** ein Schalter pro Uhr schickt ihr die Benachrichtigungen der gewaehlten Apps; am Handgelenk verwerfen, eine Schaltflaeche druecken oder antworten. Ein Anruf klingelt als Anruf, mit Annehmen und Ablehnen.
- **Runde Displays:** jede Liste auf der Uhr laesst oben und unten Platz, sodass keine Schaltflaeche am Rand abgeschnitten stehen bleibt; Start, Ergebnis und Ablehnung einer Messung lassen sich scrollen.
- **EKG und Koerperzusammensetzung auf einer Samsung-Uhr,** als Einzelmessungen, wo die Uhr sie anbietet. Neu und noch wenig erprobt; keine medizinische Messung.
- **Hauttemperatur in der Nacht auf einer Pixel Watch,** und die Hauttemperatur einer Nacht zaehlt nur noch die Schlafzeit.
- **Trainings aus einer anderen App:** OpenVitals kann ein Training auf der Uhr starten, pausieren und beenden und erhaelt die Zusammenfassung.
- **Tagesziele** fuer Schritte, aktive Energie und Wasser, auf der Karte der Uhr im Telefon gesetzt.
- **Einheiten in den Einstellungen:** System, metrisch oder imperial; solange OpenVitals verbunden ist, entscheidet dessen Wahl.
- **Garmins Trink-Widget:** jedes Getraenk geht an Health Connect.
- **Uhreneinstellungen in klaren Worten,** gruppiert, mit einer Anleitung in der Dokumentation. Die neuen Zeilen gibt es vorerst auf Englisch und Deutsch.
- **Hardwarebericht der Uhr,** auf der Uhr und im Telefon, zum Teilen mit einer Fehlermeldung.
- **Auto-Pause** fuer jede Sportart mit Route, und eine Radfahrt wird angeboten, wenn die Uhr eine bemerkt.
- **Korrekturen:** ein auf der Uhr erfasster Wert haelt die folgenden Synchronisierungen nicht mehr an; spaet gemeldete Schritte (OnePlus Watch 2R) gehen nicht mehr verloren; eine OnePlus Watch wird zum Koppeln angeboten; die Samsung-Quellen erholen sich nach einem Neustart der Plattform; ein getipptes Fortsetzen pausiert nicht sofort wieder; kyrillische Kalendertitel erreichen eine Garmin-Uhr.

### Italiano

- **Notifiche del telefono su un orologio Wear OS:** un interruttore per orologio gli invia le notifiche delle app scelte; dal polso puoi ignorarle, premere un pulsante o rispondere. Una chiamata squilla come chiamata, con rispondi e rifiuta.
- **Schermi rotondi:** ogni elenco dell'orologio lascia spazio in alto e in basso, cosi nessun pulsante resta tagliato dal bordo; l'avvio, il risultato e il rifiuto di una misurazione scorrono.
- **ECG e composizione corporea su un orologio Samsung,** come misurazioni singole dove l'orologio le offre. Nuove e ancora poco provate; non sono misurazioni mediche.
- **Temperatura cutanea notturna su un Pixel Watch,** e quella di una notte conta ora solo il tempo di sonno.
- **Allenamenti da un'altra app:** OpenVitals puo avviare, mettere in pausa e fermare un allenamento sull'orologio e ne riceve il riepilogo.
- **Obiettivi giornalieri** di passi, energia attiva e acqua, impostati sulla scheda dell'orologio nel telefono.
- **Unita nelle Impostazioni:** sistema, metrico o imperiale; decide OpenVitals finche e connesso.
- **Widget idratazione di Garmin:** ogni bevanda va in Health Connect.
- **Impostazioni dell'orologio in parole semplici,** raggruppate, con una guida nella documentazione. Le nuove righe sono per ora in inglese e tedesco.
- **Rapporto hardware dell'orologio,** sull'orologio e sul telefono, da condividere con una segnalazione.
- **Pausa automatica** per ogni sport con percorso, e l'orologio propone un giro in bici quando ne nota uno.
- **Correzioni:** un valore registrato sull'orologio non blocca piu le sincronizzazioni successive; i passi segnalati in ritardo (OnePlus Watch 2R) non vanno piu persi; un OnePlus Watch viene proposto per l'abbinamento; le sorgenti Samsung si riprendono dopo un riavvio della piattaforma; un tocco su Riprendi non rimette subito in pausa; i titoli di calendario in cirillico arrivano a un orologio Garmin.

### Eesti

- **Telefoni teavitused Wear OS-i kellal:** iga kella luliti saadab sellele valitud rakenduste teavitused; randmelt saab neid sulgeda, nuppu vajutada voi vastata. Helisev kone heliseb konena, vastamise ja keeldumisega.
- **Umarad ekraanid:** kella iga loend jatab ules ja alla ruumi, nii et ukski nupp ei jaa serva taha loigatuna; mootmise algus, tulemus ja keeldumine on keritavad.
- **EKG ja kehakoostis Samsungi kellal,** uksikmootmistena seal, kus kell neid pakub. Uus ja veel vahe proovitud; ei ole meditsiiniline mootmine.
- **Nahatemperatuur oosel Pixel Watchil,** ja oo nahatemperatuur arvestab nuud ainult uneaega.
- **Treeningud teisest rakendusest:** OpenVitals saab kellal treeningu alustada, peatada ja lopetada ning saab selle kokkuvotte.
- **Paevaeesmargid** sammudele, aktiivsele energiale ja veele, seatud kella kaardil telefonis.
- **Uhikud seadetes:** susteem, meetriline voi imperiaalne; kuni OpenVitals on uhendatud, otsustab selle valik.
- **Garmini joomisvidin:** iga jook laheb Health Connecti.
- **Kella seaded lihtsate sonadega,** ruhmitatult, juhendiga dokumentatsioonis. Uued read on esialgu inglise ja saksa keeles.
- **Kella riistvararaport,** kellal ja telefonis, veateatega jagamiseks.
- **Automaatne paus** igal marsruudiga spordialal, ja kell pakub rattasoitu, kui seda margkab.
- **Parandused:** kellal logitud vaartus ei peata enam jargmisi sunkroonimisi; hilja teatatud sammud (OnePlus Watch 2R) ei lahe enam kaduma; OnePlus Watchi pakutakse sidumiseks; Samsungi allikad taastuvad parast platvormi taaskaivitust; Jatka puudutamine ei peata kohe uuesti; kirillitsas kalendripealkirjad jouavad Garmini kellale.

### Portugues

- **Notificacoes do telemovel num relogio Wear OS:** um interruptor por relogio envia-lhe as notificacoes das apps escolhidas; no pulso pode ignorar, premir um botao ou responder. Uma chamada toca como chamada, com atender e recusar.
- **Ecras redondos:** cada lista do relogio deixa espaco em cima e em baixo, para que nenhum botao fique cortado na margem; o inicio, o resultado e a recusa de uma medicao deslocam-se.
- **ECG e composicao corporal num relogio Samsung,** como medicoes pontuais onde o relogio as oferece. Novo e ainda pouco testado; nao e uma medicao medica.
- **Temperatura da pele a noite num Pixel Watch,** e a de uma noite conta agora apenas o tempo a dormir.
- **Treinos a partir de outra app:** o OpenVitals pode iniciar, pausar e parar um treino no relogio e recebe o resumo.
- **Objetivos diarios** de passos, energia ativa e agua, definidos no cartao do relogio no telemovel.
- **Unidades nas Definicoes:** sistema, metrico ou imperial; decide o OpenVitals enquanto estiver ligado.
- **Widget de hidratacao da Garmin:** cada bebida vai para o Health Connect.
- **Definicoes do relogio em palavras simples,** agrupadas, com um guia na documentacao. As novas linhas estao por agora em ingles e alemao.
- **Relatorio de hardware do relogio,** no relogio e no telemovel, para partilhar com um problema.
- **Pausa automatica** em todos os desportos com percurso, e o relogio propoe um passeio de bicicleta quando deteta um.
- **Correcoes:** um valor registado no relogio ja nao para as sincronizacoes seguintes; os passos comunicados tarde (OnePlus Watch 2R) ja nao se perdem; um OnePlus Watch e proposto para emparelhar; as fontes da Samsung recuperam depois de a plataforma reiniciar; tocar em Retomar ja nao volta a pausar de imediato; os titulos de calendario em cirilico chegam a um relogio Garmin.

## 0.5.0 - 2026-11-24

### English

- **The watch app, new from the dashboard down.** Tap a figure for its own screen: today's chart, low, average and high, the last days, the time in each heart rate zone, and last night's HRV, blood oxygen, skin temperature, breathing rate and sleep stages.
- **The quick log on the watch:** water, weight, blood pressure, body fat, blood oxygen, breathing rate, body temperature, blood glucose, height and a one-minute breathing exercise, in the order you choose. Each sync writes them to Health Connect.
- **Spot measurements:** heart rate, a three-minute HRV, air pressure, and blood oxygen on a Samsung watch, with progress along the screen's edge and a buzz at the end.
- **Tiles and complications.** "OpenWatch Today" and "OpenWatch Quick log" tiles, a tile editor for the dashboard, and complications for heart rate, steps and floors.
- **Workouts:** pages for controls, overview, zones and pace; heart rate every second; auto-pause with GPS; a summary with zones, training load, energy, splits and VO2 max; a two-minute recovery measurement; and an offer to record a walk or run the watch noticed. Health Connect gets the laps, the figures and a VO2 max reading.
- **The phone's figures on the watch:** sleep and its stages, resting heart rate, active calories and distance, the zones and the body profile.
- **Settings on the watch,** with metric or imperial units and a line that says what each recording setting does.
- **Standard Bluetooth devices on the phone:** heart rate straps, weight scales, blood pressure monitors and glucose meters. New and not yet tried with many devices.
- **Update phone and watch together:** they speak a new version of their link, and an older one asks to be updated. The phone asks for new Health Connect permissions for what the watch logs and the new devices measure.
- **Skin temperature** waits for three nights of your own baseline instead of writing them as "no change". Breathing rate is written by default, and the watch's night is written beside another app's.
- **Languages.** The phone app is complete in Arabic and Hebrew, and the watch app speaks every language of the phone app.
- **Fixes:** the live heart rate no longer blocks the watch's status; a long workout route keeps its end; the watch warns before data the phone has not fetched is pruned; a failed read shows as a failure; the add flows survive Android reclaiming the app.

### Espanol

- **La app del reloj, nueva de arriba abajo.** Toca una cifra para abrir su propia pantalla: el grafico de hoy, minimo, media y maximo, los ultimos dias, el tiempo en cada zona de frecuencia cardiaca, y la VFC, el oxigeno en sangre, la temperatura de la piel, la frecuencia respiratoria y las fases del sueno de la ultima noche.
- **El registro rapido en el reloj:** agua, peso, presion arterial, grasa corporal, oxigeno en sangre, frecuencia respiratoria, temperatura corporal, glucosa en sangre, altura y un ejercicio de respiracion de un minuto, en el orden que elijas. Cada sincronizacion los escribe en Health Connect.
- **Mediciones puntuales:** pulso, una VFC de tres minutos, presion atmosferica y, en un reloj Samsung, oxigeno en sangre, con el progreso a lo largo del borde de la pantalla y una vibracion al final.
- **Tarjetas y complicaciones.** Las tarjetas "OpenWatch Hoy" y "OpenWatch Registro rapido", un editor de tarjetas para el panel y complicaciones de pulso, pasos y pisos.
- **Entrenamientos:** paginas para los controles, la vista general, las zonas y el ritmo; el pulso cada segundo; pausa automatica con GPS; un resumen con zonas, carga de entrenamiento, energia, parciales y VO2 max; una medicion de recuperacion de dos minutos; y la propuesta de registrar una caminata o carrera que el reloj ha detectado. Health Connect recibe las vueltas, las cifras y una lectura de VO2 max.
- **Las cifras del telefono en el reloj:** el sueno y sus fases, la frecuencia cardiaca en reposo, las calorias activas y la distancia, las zonas y el perfil corporal.
- **Ajustes en el reloj,** con unidades metricas o imperiales y una linea que dice que hace cada ajuste de registro.
- **Dispositivos Bluetooth estandar en el telefono:** bandas de frecuencia cardiaca, basculas, tensiometros y glucometros. Es nuevo y aun no se ha probado con muchos dispositivos.
- **Actualiza el telefono y el reloj a la vez:** usan una nueva version de su conexion, y uno mas antiguo pide que lo actualices. El telefono pide nuevos permisos de Health Connect para lo que registra el reloj y lo que miden los nuevos dispositivos.
- **La temperatura de la piel** espera tres noches para formar tu propia referencia en lugar de escribirlas como "sin cambios". La frecuencia respiratoria se escribe por defecto, y la noche del reloj se escribe junto a la de otra app.
- **Idiomas.** La app del telefono esta completa en arabe y hebreo, y la app del reloj habla todos los idiomas de la app del telefono.
- **Correcciones:** el pulso en directo ya no bloquea el estado del reloj; una ruta de entrenamiento larga conserva su final; el reloj avisa antes de descartar datos que el telefono aun no ha recogido; una lectura fallida se muestra como un fallo; los pasos para anadir un dispositivo ya no se pierden cuando Android cierra la app.

### Deutsch

- **Die Uhr-App, neu vom Dashboard an.** Tippe auf einen Wert fuer seinen eigenen Bildschirm: das Diagramm von heute, Tief, Durchschnitt und Hoch, die letzten Tage, die Zeit in jeder Herzfrequenzzone sowie HRV, Blutsauerstoff, Hauttemperatur, Atemfrequenz und Schlafphasen der letzten Nacht.
- **Der Schnelleintrag auf der Uhr:** Wasser, Gewicht, Blutdruck, Koerperfett, Blutsauerstoff, Atemfrequenz, Koerpertemperatur, Blutzucker, Groesse und eine einminuetige Atemuebung, in der Reihenfolge, die du waehlst. Jeder Sync schreibt sie in Health Connect.
- **Einzelmessungen:** Puls, eine dreiminuetige HRV, Luftdruck und auf einer Samsung-Uhr Blutsauerstoff, mit dem Fortschritt am Bildschirmrand und einem Vibrieren am Ende.
- **Kacheln und Komplikationen.** Die Kacheln "OpenWatch Heute" und "OpenWatch Schnelleintrag", ein Kachel-Editor fuer das Dashboard und Komplikationen fuer Puls, Schritte und Etagen.
- **Trainings:** Seiten fuer Steuerung, Uebersicht, Zonen und Tempo; der Puls jede Sekunde; Auto-Pause mit GPS; eine Zusammenfassung mit Zonen, Trainingslast, Energie, Kilometerzeiten und VO2max; eine zweiminuetige Erholungsmessung; und das Angebot, einen Gang oder Lauf aufzuzeichnen, den die Uhr bemerkt hat. Health Connect erhaelt die Runden, die Werte und einen VO2max-Wert.
- **Die Werte des Telefons auf der Uhr:** Schlaf und seine Phasen, Ruheherzfrequenz, Aktivkalorien und Strecke, die Zonen und das Koerperprofil.
- **Einstellungen auf der Uhr,** mit metrischen oder imperialen Einheiten und einer Zeile, die sagt, was jede Aufzeichnungseinstellung tut.
- **Standard-Bluetooth-Geraete am Telefon:** Herzfrequenzgurte, Waagen, Blutdruckmessgeraete und Blutzuckermessgeraete. Neu und noch mit wenigen Geraeten erprobt.
- **Telefon und Uhr gemeinsam aktualisieren:** Sie sprechen eine neue Version ihrer Verbindung, und eine aeltere bittet um ein Update. Das Telefon fragt nach neuen Health-Connect-Berechtigungen fuer das, was die Uhr eintraegt und die neuen Geraete messen.
- **Hauttemperatur** wartet drei Naechte auf deinen eigenen Ausgangswert, statt sie als "keine Aenderung" zu schreiben. Die Atemfrequenz wird standardmaessig geschrieben, und die Nacht der Uhr wird neben der einer anderen App geschrieben.
- **Sprachen.** Die Telefon-App ist vollstaendig auf Arabisch und Hebraeisch, und die Uhr-App spricht jede Sprache der Telefon-App.
- **Korrekturen:** Der Live-Puls blockiert den Status der Uhr nicht mehr; eine lange Trainingsroute behaelt ihr Ende; die Uhr warnt, bevor Daten geloescht werden, die das Telefon noch nicht abgeholt hat; ein fehlgeschlagenes Lesen zeigt sich als Fehler; das Hinzufuegen geht nicht mehr verloren, wenn Android die App beendet.

### Italiano

- **L'app dell'orologio, nuova dalla dashboard in giu.** Tocca un valore per aprire la sua schermata: il grafico di oggi, minimo, media e massimo, gli ultimi giorni, il tempo in ogni zona di frequenza cardiaca, e HRV, ossigeno nel sangue, temperatura cutanea, frequenza respiratoria e fasi del sonno dell'ultima notte.
- **Il registro rapido sull'orologio:** acqua, peso, pressione sanguigna, grasso corporeo, ossigeno nel sangue, frequenza respiratoria, temperatura corporea, glucosio nel sangue, altezza e un esercizio di respirazione di un minuto, nell'ordine che scegli. Ogni sincronizzazione li scrive in Health Connect.
- **Misurazioni puntuali:** frequenza cardiaca, un'HRV di tre minuti, pressione atmosferica e, su un orologio Samsung, ossigeno nel sangue, con l'avanzamento lungo il bordo dello schermo e una vibrazione alla fine.
- **Riquadri e complicazioni.** I riquadri "OpenWatch Oggi" e "OpenWatch Registro rapido", un editor dei riquadri della dashboard e complicazioni per frequenza cardiaca, passi e piani.
- **Allenamenti:** pagine per comandi, panoramica, zone e passo; frequenza cardiaca ogni secondo; pausa automatica con il GPS; un riepilogo con zone, carico di allenamento, energia, parziali e VO2 max; una misurazione del recupero di due minuti; e la proposta di registrare una camminata o una corsa che l'orologio ha notato. Health Connect riceve i giri, i valori e una lettura di VO2 max.
- **I valori del telefono sull'orologio:** il sonno e le sue fasi, la frequenza cardiaca a riposo, le calorie attive e la distanza, le zone e il profilo corporeo.
- **Impostazioni sull'orologio,** con unita metriche o imperiali e una riga che dice cosa fa ogni impostazione di registrazione.
- **Dispositivi Bluetooth standard sul telefono:** fasce cardio, bilance, misuratori di pressione e glucometri. Sono nuovi e non ancora provati con molti dispositivi.
- **Aggiorna telefono e orologio insieme:** parlano una nuova versione del loro collegamento, e uno piu vecchio chiede di essere aggiornato. Il telefono chiede nuovi permessi di Health Connect per cio che l'orologio registra e per cio che misurano i nuovi dispositivi.
- **La temperatura cutanea** aspetta tre notti per il tuo riferimento personale invece di scriverle come "nessuna variazione". La frequenza respiratoria viene scritta per impostazione predefinita, e la notte dell'orologio viene scritta accanto a quella di un'altra app.
- **Lingue.** L'app del telefono e completa in arabo ed ebraico, e l'app dell'orologio parla tutte le lingue dell'app del telefono.
- **Correzioni:** la frequenza cardiaca in tempo reale non blocca piu lo stato dell'orologio; il percorso di un allenamento lungo mantiene la sua fine; l'orologio avvisa prima che vengano eliminati dati che il telefono non ha ancora prelevato; una lettura fallita appare come un errore; le procedure di aggiunta sopravvivono quando Android chiude l'app per liberare memoria.

### Eesti

- **Kellarakendus, uus avaekraanist peale.** Puuduta naitajat, et avada selle oma ekraan: tanane graafik, madalaim, keskmine ja korgeim, viimased paevad, aeg igas pulsitsoonis ning eelmise oo HRV, vere hapnikusisaldus, naha temperatuur, hingamissagedus ja unefaasid.
- **Kiirlogi kellas:** vesi, kaal, vererohk, keharasv, vere hapnikusisaldus, hingamissagedus, kehatemperatuur, veresuhkur, pikkus ja uheminutiline hingamisharjutus, sinu valitud jarjekorras. Iga sunkroonimine kirjutab need Health Connecti.
- **Uhekordsed mootmised:** pulss, kolmeminutiline HRV, ohurohk ning Samsungi kellas vere hapnikusisaldus, edenemisega ekraani serval ja varinaga lopus.
- **Paanid ja tusistused.** Paanid "OpenWatch tana" ja "OpenWatch kiirlogi", avaekraani paanide redaktor ning tusistused pulsi, sammude ja korruste jaoks.
- **Treeningud:** lehed juhtnuppude, ulevaate, tsoonide ja tempo jaoks; pulss iga sekund; automaatne paus GPS-iga; kokkuvote tsoonide, treeningukoormuse, energia, kilomeetriaegade ja VO2 maxiga; kaheminutiline taastumise mootmine; ning pakkumine salvestada kond voi jooks, mille kell markas. Health Connect saab ringid, naitajad ja VO2 maxi naidu.
- **Telefoni naitajad kellas:** uni ja selle faasid, puhkeoleku pulss, aktiivsed kalorid ja vahemaa, tsoonid ja kehaprofiil.
- **Seaded kellas**, meetriliste voi inglise uhikutega ning reaga, mis utleb, mida iga salvestamise seade teeb.
- **Standardsed Bluetoothi seadmed telefonis:** pulsivood, kaalud, vererohumootjad ja glukomeetrid. Uued ja paljude seadmetega veel proovimata.
- **Uuenda telefon ja kell korraga:** need raagivad oma uhenduse uut versiooni ja vanem palub end uuendada. Telefon kusib uusi Health Connecti lube selle jaoks, mida kell logib ja uued seadmed moodavad.
- **Naha temperatuur** ootab kolm ood sinu oma lahtetaseme jaoks, selle asemel et kirjutada need kui "muutust pole". Hingamissagedus kirjutatakse vaikimisi ja kella oo kirjutatakse teise rakenduse oo korvale.
- **Keeled.** Telefonirakendus on taielikult araabia ja heebrea keeles ning kellarakendus raagib koiki telefonirakenduse keeli.
- **Parandused:** reaalajas pulss ei blokeeri enam kella olekut; pika treeningu marsruut sailitab oma lopu; kell hoiatab, enne kui kustutatakse andmed, mida telefon pole katte saanud; ebaonnestunud lugemine naidatakse ebaonnestumisena; lisamise sammud peavad vastu, kui Android rakenduse malust eemaldab.

### Portugues

- **A app do relogio, nova de cima a baixo.** Toque num valor para abrir o seu proprio ecra: o grafico de hoje, minimo, media e maximo, os ultimos dias, o tempo em cada zona de frequencia cardiaca, e a VFC, o oxigenio no sangue, a temperatura da pele, a frequencia respiratoria e as fases do sono da ultima noite.
- **O registo rapido no relogio:** agua, peso, tensao arterial, gordura corporal, oxigenio no sangue, frequencia respiratoria, temperatura corporal, glicose no sangue, altura e um exercicio de respiracao de um minuto, pela ordem que escolher. Cada sincronizacao grava-os no Health Connect.
- **Medicoes pontuais:** pulsacao, uma VFC de tres minutos, pressao atmosferica e, num relogio Samsung, oxigenio no sangue, com o progresso ao longo da margem do ecra e uma vibracao no fim.
- **Mosaicos e complicacoes.** Os mosaicos "OpenWatch Hoje" e "OpenWatch Registo rapido", um editor de mosaicos para o painel e complicacoes de pulsacao, passos e andares.
- **Treinos:** paginas para os controlos, a vista geral, as zonas e o ritmo; a pulsacao a cada segundo; pausa automatica com GPS; um resumo com zonas, carga de treino, energia, parciais e VO2 max; uma medicao de recuperacao de dois minutos; e a proposta de registar uma caminhada ou corrida que o relogio detetou. O Health Connect recebe as voltas, os valores e uma leitura de VO2 max.
- **Os valores do telemovel no relogio:** o sono e as suas fases, a frequencia cardiaca em repouso, as calorias ativas e a distancia, as zonas e o perfil corporal.
- **Definicoes no relogio,** com unidades metricas ou imperiais e uma linha que diz o que faz cada definicao de registo.
- **Dispositivos Bluetooth padrao no telemovel:** cintas de frequencia cardiaca, balancas, medidores de tensao arterial e glucometros. Novo e ainda pouco testado com dispositivos reais.
- **Atualize o telemovel e o relogio em conjunto:** usam uma nova versao da sua ligacao, e um mais antigo pede para ser atualizado. O telemovel pede novas permissoes do Health Connect para o que o relogio regista e o que os novos dispositivos medem.
- **A temperatura da pele** espera tres noites para formar a sua propria referencia, em vez de as gravar como "sem alteracao". A frequencia respiratoria passa a ser gravada por predefinicao, e a noite do relogio fica gravada ao lado da de outra app.
- **Idiomas.** A app do telemovel esta completa em arabe e hebraico, e a app do relogio fala todos os idiomas da app do telemovel.
- **Correcoes:** a pulsacao em direto ja nao bloqueia o estado do relogio; uma rota de treino longa mantem o seu fim; o relogio avisa antes de eliminar dados que o telemovel ainda nao foi buscar; uma leitura falhada aparece como falha; os passos para adicionar um dispositivo ja nao se perdem quando o Android fecha a app.

## 0.4.1 - 2026-11-22

### English

- **What OpenWatch reads and writes.** A screen lists every Health Connect data type the app writes, under the device it comes from, every type it reads and why, and what the watch app asks for. It opens from Settings, the Health Connect setup and Health Connect's own permission page.
- **Notifications on the watch.** "Only apps I choose" sends only the apps you switch on. "Hide sensitive content", on by default, sends only the title where Android hides an app's content on the lock screen; a secret notification never reaches the watch.
- **Connected apps names the app.** Each card shows the package name and signing key, and warns when an app takes another app's name.
- **A running workout on the watch face**, with its sport and a stopwatch, or Paused.
- **Two permissions fewer.** No more reading steps or writing wheelchair pushes, which nothing used.
- **A sync that fails says why**, in your language, and a missing permission or a paused sync waits for you instead of being retried. Several devices sync at once, and a scheduled sync continues in follow-up runs instead of being stopped partway.
- **Secrets stay on this phone.** The scale's key and the watch link tokens are kept encrypted under an Android Keystore key, and stay behind when the app moves to a new phone, as does the list of apps you allowed.
- **A second watch of the same kind** writes records of its own instead of overwriting the first's. Garmin wellness records now say a Garmin watch recorded them, and the scale reaches connected apps under a random id instead of its Bluetooth address.
- **Breathing rate on more nights**, from one clear reading when the second method finds none.
- **Languages.** The new screens and messages are translated into all thirteen languages.
- **Fixes:** a Garmin watch no longer stops syncing for one missing permission; a large first sync no longer fails in Health Connect; a Garmin workout waits on the phone while sync is paused instead of being written or lost; one damaged device entry no longer forgets every device; Garmin replies over 375 bytes go in parts, so a vivoactive 5 takes them; a deleted weigh-in no longer comes back; pairing failures and a failed find are shown in your language.

### Espanol

- **Que lee y escribe OpenWatch.** Una pantalla enumera cada tipo de dato de Health Connect que la app escribe, bajo el dispositivo del que viene, cada tipo que lee y para que, y lo que pide la app del reloj. Se abre desde Ajustes, la configuracion de Health Connect y la propia pagina de permisos de Health Connect.
- **Notificaciones en el reloj.** "Solo las apps que elija" envia solo las apps que actives. "Ocultar contenido sensible", activado por defecto, envia solo el titulo cuando Android oculta el contenido de una app en la pantalla de bloqueo; una notificacion secreta nunca llega al reloj.
- **Apps conectadas identifica la app.** Cada tarjeta muestra el nombre del paquete y la clave de firma, y avisa cuando una app usa el nombre de otra.
- **Un entrenamiento en curso en la esfera del reloj**, con su deporte y un cronometro, o En pausa.
- **Dos permisos menos.** Ya no se leen pasos ni se escriben impulsos de silla de ruedas, que nada usaba.
- **Una sincronizacion fallida dice por que**, en tu idioma, y un permiso que falta o una sincronizacion en pausa esperan por ti en lugar de reintentarse. Varios dispositivos se sincronizan a la vez, y una sincronizacion programada continua en ejecuciones siguientes en lugar de quedarse a medias.
- **Los secretos se quedan en este telefono.** La clave de la bascula y los tokens de enlace de los relojes se guardan cifrados con una clave del Android Keystore, y no pasan a un telefono nuevo, igual que la lista de apps que permitiste.
- **Un segundo reloj del mismo tipo** escribe sus propios registros en lugar de sobrescribir los del primero. Los registros de bienestar de Garmin dicen ahora que los registro un reloj Garmin, y la bascula llega a las apps conectadas con un id aleatorio en lugar de su direccion Bluetooth.
- **Frecuencia respiratoria en mas noches**, con una lectura clara cuando el segundo metodo no encuentra ninguna.
- **Idiomas.** Las nuevas pantallas y mensajes estan traducidos a los trece idiomas.
- **Correcciones:** un reloj Garmin ya no deja de sincronizar por un permiso que falta; una primera sincronizacion grande ya no falla en Health Connect; un entrenamiento de Garmin espera en el telefono mientras la sincronizacion esta en pausa en lugar de escribirse o perderse; una entrada de dispositivo danada ya no hace olvidar todos los dispositivos; las respuestas a Garmin de mas de 375 bytes van por partes, asi que un vivoactive 5 las acepta; una pesada borrada ya no vuelve; los fallos de emparejamiento y una busqueda fallida se muestran en tu idioma.

### Deutsch

- **Was OpenWatch liest und schreibt.** Ein Bildschirm listet jeden Health-Connect-Datentyp, den die App schreibt, unter dem Geraet, von dem er kommt, jeden Typ, den sie liest, und wofuer, und was die Uhr-App anfragt. Er oeffnet sich aus den Einstellungen, der Health-Connect-Einrichtung und der Berechtigungsseite von Health Connect selbst.
- **Benachrichtigungen auf der Uhr.** "Nur ausgewaehlte Apps" sendet nur die Apps, die du einschaltest. "Sensible Inhalte ausblenden", standardmaessig an, sendet nur den Titel, wo Android die Inhalte einer App auf dem Sperrbildschirm ausblendet; eine geheime Benachrichtigung erreicht die Uhr nie.
- **Verbundene Apps nennt die App.** Jede Karte zeigt den Paketnamen und den Signaturschluessel und warnt, wenn eine App den Namen einer anderen App annimmt.
- **Ein laufendes Training auf dem Zifferblatt**, mit Sportart und Stoppuhr oder Pausiert.
- **Zwei Berechtigungen weniger.** Kein Lesen von Schritten und kein Schreiben von Rollstuhlschueben mehr, die nichts nutzte.
- **Ein fehlgeschlagener Sync sagt, warum**, in deiner Sprache, und eine fehlende Berechtigung oder ein pausierter Sync wartet auf dich, statt wiederholt zu werden. Mehrere Geraete synchronisieren gleichzeitig, und ein geplanter Sync laeuft in Folgelaeufen weiter, statt mittendrin gestoppt zu werden.
- **Geheimnisse bleiben auf diesem Telefon.** Der Schluessel der Waage und die Verbindungstoken der Uhren werden verschluesselt unter einem Schluessel des Android Keystore gespeichert und bleiben zurueck, wenn die App auf ein neues Telefon umzieht, ebenso die Liste der erlaubten Apps.
- **Eine zweite Uhr derselben Art** schreibt eigene Eintraege, statt die der ersten zu ueberschreiben. Garmin-Wellness-Eintraege sagen jetzt, dass eine Garmin-Uhr sie aufgezeichnet hat, und die Waage erscheint in verbundenen Apps unter einer zufaelligen ID statt ihrer Bluetooth-Adresse.
- **Atemfrequenz in mehr Naechten**, aus einer klaren Messung, wenn die zweite Methode keine findet.
- **Sprachen.** Die neuen Bildschirme und Meldungen sind in alle dreizehn Sprachen uebersetzt.
- **Korrekturen:** Eine Garmin-Uhr hoert wegen einer fehlenden Berechtigung nicht mehr auf zu synchronisieren; ein grosser erster Sync scheitert nicht mehr in Health Connect; ein Garmin-Training wartet bei pausiertem Sync auf dem Telefon, statt geschrieben zu werden oder verloren zu gehen; ein beschaedigter Geraeteeintrag laesst nicht mehr alle Geraete vergessen; Antworten an Garmin ueber 375 Bytes gehen in Teilen, sodass eine vivoactive 5 sie annimmt; eine geloeschte Wiegung kommt nicht mehr zurueck; Kopplungsfehler und eine fehlgeschlagene Suche werden in deiner Sprache angezeigt.

### Italiano

- **Cosa legge e scrive OpenWatch.** Una schermata elenca ogni tipo di dato di Health Connect che l'app scrive, sotto il dispositivo da cui proviene, ogni tipo che legge e a cosa serve, e cosa chiede l'app dell'orologio. Si apre dalle Impostazioni, dalla configurazione di Health Connect e dalla pagina dei permessi di Health Connect stessa.
- **Notifiche sull'orologio.** "Solo le app che scelgo" invia solo le app che attivi. "Nascondi contenuti sensibili", attivo per impostazione predefinita, invia solo il titolo dove Android nasconde il contenuto di un'app sulla schermata di blocco; una notifica segreta non arriva mai all'orologio.
- **App collegate identifica l'app.** Ogni scheda mostra il nome del pacchetto e la chiave di firma, e avvisa quando un'app usa il nome di un'altra.
- **Un allenamento in corso sul quadrante**, con lo sport e un cronometro, o In pausa.
- **Due permessi in meno.** Non si leggono piu i passi e non si scrivono piu le spinte in sedia a rotelle, che nulla usava.
- **Una sincronizzazione fallita dice perche**, nella tua lingua, e un permesso mancante o una sincronizzazione in pausa aspettano te invece di essere ritentati. Piu dispositivi si sincronizzano insieme, e una sincronizzazione pianificata continua in esecuzioni successive invece di fermarsi a meta.
- **I segreti restano su questo telefono.** La chiave della bilancia e i token di collegamento degli orologi sono conservati cifrati con una chiave dell'Android Keystore e restano indietro quando l'app passa a un nuovo telefono, come l'elenco delle app consentite.
- **Un secondo orologio dello stesso tipo** scrive record propri invece di sovrascrivere quelli del primo. I record di benessere Garmin ora dicono che li ha registrati un orologio Garmin, e la bilancia arriva alle app collegate con un id casuale invece del suo indirizzo Bluetooth.
- **Frequenza respiratoria in piu notti**, da una lettura chiara quando il secondo metodo non ne trova.
- **Lingue.** Le nuove schermate e i nuovi messaggi sono tradotti in tutte le tredici lingue.
- **Correzioni:** un orologio Garmin non smette piu di sincronizzarsi per un permesso mancante; una prima sincronizzazione grande non fallisce piu in Health Connect; un allenamento Garmin aspetta sul telefono mentre la sincronizzazione e in pausa invece di essere scritto o perso; una voce di dispositivo danneggiata non fa piu dimenticare tutti i dispositivi; le risposte a Garmin oltre i 375 byte vanno in parti, cosi un vivoactive 5 le accetta; una pesata eliminata non torna piu; gli errori di abbinamento e una ricerca fallita vengono mostrati nella tua lingua.

### Eesti

- **Mida OpenWatch loeb ja kirjutab.** Ekraan loetleb iga Health Connecti andmetuubi, mille rakendus kirjutab, selle seadme all, kust see tuleb, iga tuubi, mida see loeb, ja milleks, ning mida kellarakendus kusib. See avaneb Seadetest, Health Connecti seadistusest ja Health Connecti enda loade lehelt.
- **Teavitused kellas.** "Ainult minu valitud rakendused" saadab ainult sisse lulitatud rakendused. "Peida tundlik sisu", vaikimisi sees, saadab ainult pealkirja, kui Android peidab rakenduse sisu lukustuskuval; salajane teavitus ei joua kunagi kella.
- **Uhendatud rakendused nimetab rakenduse.** Iga kaart naitab paketi nime ja allkirjavotit ning hoiatab, kui rakendus votab teise rakenduse nime.
- **Kaimasolev treening kella sihverplaadil**, spordiala ja stopperiga voi Peatatud.
- **Kaks luba vahem.** Enam ei loeta samme ega kirjutata ratastooli tougeid, mida miski ei kasutanud.
- **Ebaonnestunud sunkroonimine utleb, miks**, sinu keeles, ning puuduv luba voi peatatud sunkroonimine ootab sind, selle asemel et uuesti proovida. Mitu seadet sunkroonivad korraga ja ajastatud sunkroonimine jatkub jargmistes kaivitustes, selle asemel et poole peal peatuda.
- **Saladused jaavad sellesse telefoni.** Kaalu votit ja kellade uhendusmarke hoitakse krupteeritult Android Keystore'i votmega ning need jaavad maha, kui rakendus kolib uude telefoni, nagu ka lubatud rakenduste loend.
- **Teine sama tuupi kell** kirjutab oma kirjed, selle asemel et esimese omad ule kirjutada. Garmini heaolukirjed utlevad nuud, et need salvestas Garmini kell, ja kaal jouab uhendatud rakendusteni juhusliku ID-ga, mitte oma Bluetoothi aadressiga.
- **Hingamissagedus rohkematel oodel**, uhest selgest lugemist, kui teine meetod ei leia uhtegi.
- **Keeled.** Uued ekraanid ja teated on tolgitud koigisse kolmeteistkumnesse keelde.
- **Parandused:** Garmini kell ei lopeta enam sunkroonimist uhe puuduva loa parast; suur esimene sunkroonimine ei ebaonnestu enam Health Connectis; Garmini treening ootab telefonis, kui sunkroonimine on peatatud, selle asemel et kirjutada voi kaduma minna; uks kahjustatud seadmekirje ei lase enam koiki seadmeid unustada; Garmini vastused ule 375 baidi lahevad osadena, nii et vivoactive 5 votab need vastu; kustutatud kaalumine ei tule enam tagasi; sidumisvead ja ebaonnestunud otsing naidatakse sinu keeles.

### Portugues

- **O que o OpenWatch le e escreve.** Um ecra lista cada tipo de dado do Health Connect que a app escreve, sob o dispositivo de onde vem, cada tipo que le e para que, e o que a app do relogio pede. Abre-se a partir das Definicoes, da configuracao do Health Connect e da propria pagina de permissoes do Health Connect.
- **Notificacoes no relogio.** "Apenas as apps que escolho" envia apenas as apps que ativar. "Ocultar conteudo sensivel", ativo por predefinicao, envia apenas o titulo quando o Android oculta o conteudo de uma app no ecra de bloqueio; uma notificacao secreta nunca chega ao relogio.
- **Apps ligadas identifica a app.** Cada cartao mostra o nome do pacote e a chave de assinatura, e avisa quando uma app usa o nome de outra.
- **Um treino em curso no mostrador do relogio**, com o desporto e um cronometro, ou Em pausa.
- **Duas permissoes a menos.** Ja nao se leem passos nem se escrevem impulsos de cadeira de rodas, que nada usava.
- **Uma sincronizacao falhada diz porque**, no seu idioma, e uma permissao em falta ou uma sincronizacao em pausa esperam por si em vez de serem repetidas. Varios dispositivos sincronizam ao mesmo tempo, e uma sincronizacao agendada continua em execucoes seguintes em vez de parar a meio.
- **Os segredos ficam neste telefone.** A chave da balanca e os tokens de ligacao dos relogios sao guardados cifrados com uma chave do Android Keystore e ficam para tras quando a app passa para um telefone novo, tal como a lista de apps que permitiu.
- **Um segundo relogio do mesmo tipo** escreve registos proprios em vez de substituir os do primeiro. Os registos de bem-estar da Garmin dizem agora que foram registados por um relogio Garmin, e a balanca chega as apps ligadas com um id aleatorio em vez do seu endereco Bluetooth.
- **Frequencia respiratoria em mais noites**, a partir de uma leitura clara quando o segundo metodo nao encontra nenhuma.
- **Idiomas.** Os novos ecras e mensagens estao traduzidos nos treze idiomas.
- **Correcoes:** um relogio Garmin ja nao deixa de sincronizar por uma permissao em falta; uma primeira sincronizacao grande ja nao falha no Health Connect; um treino Garmin espera no telefone enquanto a sincronizacao esta em pausa em vez de ser escrito ou perdido; uma entrada de dispositivo danificada ja nao faz esquecer todos os dispositivos; as respostas a Garmin acima de 375 bytes vao por partes, pelo que um vivoactive 5 as aceita; uma pesagem eliminada ja nao volta; as falhas de emparelhamento e uma procura falhada sao mostradas no seu idioma.

## 0.4.0 - 2026-11-15

### English

- **Today's dashboard on the watch.** The Wear OS app opens on today's steps and heart rate as the watch recorded them, with Start activity and Settings, where the status screen now lives.
- **Workouts recorded on the watch.** 18 sports with time, heart rate, distance, steps and climb, and pause, resume and stop. The phone writes each workout to Health Connect with its route, pauses and distance, and an active calories estimate from the heart rate, the distance or the sport, which needs a weight in the body profile.
- **Night measurements.** Heart rate variability from short windows of the raw PPG while you sleep, and a breathing rate from the same windows, written only when its switch is on. On a Samsung watch, SpO2 at most once an hour and the skin temperature through the night, each behind its own switch, off by default; the heart rate and HRV can also come from the Samsung Health Platform.
- **Naps, and nights without bedtime mode.** Sleep outside the main night is written as its own sleep session, and after ten still minutes with a falling heart rate the watch records every minute as in bedtime mode, until you wake or unlock the phone.
- **Power-save heart rate, and the watch's settings from the phone.** The heart rate every 10 seconds or, in power save, about every 10 minutes outside bedtime mode, and a Watch settings card on the phone that reads and changes the watch's settings.
- **One set of calculations with OpenVitals.** Both apps give the same maximum heart rate and calorie estimate from the same data. An imported workout without calories gets OpenVitals' estimate from the body profile, for every sport the Compendium covers, with no 70 kg assumed.
- **Adding a Wear OS watch needs Android's companion association.** A watch added before shows "Link watch" on its status card.
- **Connected apps is harder to trick.** A warning for an app that uses OpenVitals' name without its key, no touches through other apps' overlays, and no home screen card for an app that asks to connect.
- **Languages.** The phone app's screens are translated into all thirteen languages again. The watch app is in English and German.
- **Fixes:** Health Connect setup no longer asks for two permissions Health Connect does not define, which kept it from ever finishing.

### Espanol

- **El panel de hoy en el reloj.** La app de Wear OS se abre con los pasos y la frecuencia cardiaca de hoy tal como los registro el reloj, con Start activity y Settings, donde ahora esta la pantalla de estado.
- **Entrenamientos grabados en el reloj.** 18 deportes con tiempo, frecuencia cardiaca, distancia, pasos y desnivel, y pausa, reanudar y detener. El telefono escribe cada entrenamiento en Health Connect con su ruta, sus pausas y su distancia, y una estimacion de calorias activas a partir de la frecuencia cardiaca, la distancia o el deporte, que necesita un peso en el Perfil corporal.
- **Mediciones nocturnas.** Variabilidad de la frecuencia cardiaca a partir de ventanas cortas del PPG en bruto mientras duermes, y una frecuencia respiratoria de esas mismas ventanas, que solo se escribe con su interruptor activado. En un reloj Samsung, SpO2 como mucho una vez por hora y la temperatura de la piel durante la noche, cada una con su propio interruptor, desactivado por defecto; la frecuencia cardiaca y la VFC tambien pueden venir de la Samsung Health Platform.
- **Siestas, y noches sin el modo hora de dormir.** El sueno fuera de la noche principal se escribe como una sesion de sueno propia, y tras diez minutos quieto con la frecuencia cardiaca bajando, el reloj registra cada minuto como en el modo hora de dormir, hasta que te despiertas o desbloqueas el telefono.
- **Frecuencia cardiaca en ahorro, y los ajustes del reloj desde el telefono.** La frecuencia cardiaca cada 10 segundos o, en ahorro, aproximadamente cada 10 minutos fuera del modo hora de dormir, y una tarjeta Ajustes del reloj en el telefono que lee y cambia los ajustes del reloj.
- **Los mismos calculos que OpenVitals.** Las dos apps dan la misma frecuencia cardiaca maxima y la misma estimacion de calorias a partir de los mismos datos. Un entrenamiento importado sin calorias recibe la estimacion de OpenVitals a partir del Perfil corporal, para cada deporte que cubre el Compendium, sin suponer 70 kg.
- **Anadir un reloj Wear OS necesita la asociacion de Android.** Un reloj anadido antes muestra "Vincular reloj" en su tarjeta de estado.
- **Apps conectadas es mas dificil de enganar.** Un aviso para una app que usa el nombre de OpenVitals sin su clave, ningun toque a traves de las superposiciones de otras apps y ninguna tarjeta en la pantalla de inicio para una app que pide conectarse.
- **Idiomas.** Las pantallas de la app del telefono vuelven a estar traducidas a los trece idiomas. La app del reloj esta en ingles y aleman.
- **Correcciones:** la configuracion de Health Connect ya no pide dos permisos que Health Connect no define, lo que le impedia terminar.

### Deutsch

- **Das heutige Dashboard auf der Uhr.** Die Wear-OS-App oeffnet sich mit den heutigen Schritten und der Herzfrequenz, wie die Uhr sie aufgezeichnet hat, mit Training starten und Einstellungen, wo jetzt der Statusbildschirm liegt.
- **Auf der Uhr aufgezeichnete Trainings.** 18 Sportarten mit Zeit, Herzfrequenz, Distanz, Schritten und Anstieg sowie Pause, Fortsetzen und Stopp. Das Telefon schreibt jedes Training mit Route, Pausen und Distanz in Health Connect, dazu eine Schaetzung der aktiven Kalorien aus der Herzfrequenz, der Distanz oder der Sportart, die ein Gewicht im Koerperprofil braucht.
- **Messungen in der Nacht.** Herzfrequenzvariabilitaet aus kurzen Fenstern des rohen PPG, waehrend du schlaefst, und eine Atemfrequenz aus denselben Fenstern, die nur geschrieben wird, wenn ihr Schalter an ist. Auf einer Samsung-Uhr SpO2 hoechstens einmal pro Stunde und die Hauttemperatur die Nacht ueber, jeweils mit eigenem Schalter, standardmaessig aus; Herzfrequenz und HRV koennen auch von der Samsung Health Platform kommen.
- **Nickerchen, und Naechte ohne Schlafenszeitmodus.** Schlaf ausserhalb der Hauptnacht wird als eigene Schlafsitzung geschrieben, und nach zehn ruhigen Minuten mit sinkender Herzfrequenz zeichnet die Uhr jede Minute auf wie im Schlafenszeitmodus, bis du aufwachst oder das Telefon entsperrst.
- **Puls im Sparmodus, und die Einstellungen der Uhr vom Telefon aus.** Die Herzfrequenz alle 10 Sekunden oder im Sparmodus etwa alle 10 Minuten ausserhalb des Schlafenszeitmodus, und eine Karte Uhr-Einstellungen auf dem Telefon, die die Einstellungen der Uhr liest und aendert.
- **Dieselben Berechnungen wie OpenVitals.** Beide Apps liefern aus denselben Daten dieselbe maximale Herzfrequenz und dieselbe Kalorienschaetzung. Ein importiertes Training ohne Kalorien erhaelt die Schaetzung von OpenVitals aus dem Koerperprofil, fuer jede Sportart, die das Compendium abdeckt, ohne angenommene 70 kg.
- **Eine Wear-OS-Uhr hinzuzufuegen braucht die Android-Verknuepfung.** Eine frueher hinzugefuegte Uhr zeigt "Uhr verknuepfen" auf ihrer Statuskarte.
- **Verbundene Apps ist schwerer zu taeuschen.** Eine Warnung fuer eine App, die den Namen von OpenVitals ohne dessen Schluessel nutzt, keine Beruehrungen durch Overlays anderer Apps und keine Karte auf dem Startbildschirm fuer eine App, die sich verbinden moechte.
- **Sprachen.** Die Bildschirme der Telefon-App sind wieder in alle dreizehn Sprachen uebersetzt. Die Uhr-App gibt es auf Englisch und Deutsch.
- **Korrekturen:** Die Health-Connect-Einrichtung fragt nicht mehr nach zwei Berechtigungen, die Health Connect nicht definiert und durch die sie nie fertig wurde.

### Italiano

- **La dashboard di oggi sull'orologio.** L'app Wear OS si apre sui passi e sulla frequenza cardiaca di oggi come li ha registrati l'orologio, con Start activity e Settings, dove ora si trova la schermata di stato.
- **Allenamenti registrati sull'orologio.** 18 sport con tempo, frequenza cardiaca, distanza, passi e dislivello, e pausa, riprendi e stop. Il telefono scrive ogni allenamento in Health Connect con il suo percorso, le pause e la distanza, e una stima delle calorie attive dalla frequenza cardiaca, dalla distanza o dallo sport, che richiede un peso nel Profilo corporeo.
- **Misurazioni notturne.** Variabilita della frequenza cardiaca da brevi finestre del PPG grezzo mentre dormi, e una frequenza respiratoria dalle stesse finestre, scritta solo quando il suo interruttore e attivo. Su un orologio Samsung, SpO2 al massimo una volta all'ora e la temperatura cutanea durante la notte, ciascuna con il proprio interruttore, disattivato per impostazione predefinita; la frequenza cardiaca e l'HRV possono venire anche dalla Samsung Health Platform.
- **Pisolini, e notti senza modalita notte.** Il sonno fuori dalla notte principale viene scritto come sessione di sonno a se, e dopo dieci minuti fermi con la frequenza cardiaca in calo l'orologio registra ogni minuto come in modalita notte, finche ti svegli o sblocchi il telefono.
- **Frequenza cardiaca a risparmio, e le impostazioni dell'orologio dal telefono.** La frequenza cardiaca ogni 10 secondi o, a risparmio, circa ogni 10 minuti fuori dalla modalita notte, e una scheda Impostazioni dell'orologio sul telefono che legge e cambia le impostazioni dell'orologio.
- **Gli stessi calcoli di OpenVitals.** Le due app danno la stessa frequenza cardiaca massima e la stessa stima delle calorie dagli stessi dati. Un allenamento importato senza calorie riceve la stima di OpenVitals dal Profilo corporeo, per ogni sport coperto dal Compendium, senza supporre 70 kg.
- **Aggiungere un orologio Wear OS richiede l'associazione di Android.** Un orologio aggiunto prima mostra "Collega orologio" nella sua scheda di stato.
- **App collegate e piu difficile da ingannare.** Un avviso per un'app che usa il nome di OpenVitals senza la sua chiave, nessun tocco attraverso le sovrapposizioni di altre app e nessuna scheda nella schermata iniziale per un'app che chiede di collegarsi.
- **Lingue.** Le schermate dell'app del telefono sono di nuovo tradotte in tutte le tredici lingue. L'app dell'orologio e in inglese e tedesco.
- **Correzioni:** la configurazione di Health Connect non chiede piu due permessi che Health Connect non definisce, il che le impediva di terminare.

### Eesti

- **Tanane toolaud kellas.** Wear OS rakendus avaneb tanaste sammude ja pulsiga, nagu kell need salvestas, nuppudega Start activity ja Settings, kus on nuud olekuekraan.
- **Kellas salvestatud treeningud.** 18 spordiala aja, pulsi, vahemaa, sammude ja tousuga ning pausi, jatkamise ja peatamisega. Telefon kirjutab iga treeningu Health Connecti koos marsruudi, pauside ja vahemaaga ning aktiivsete kalorite hinnanguga pulsi, vahemaa voi spordiala pohjal, mis vajab Kehaprofiilis kaalu.
- **Oised mootmised.** Sudame loogisageduse varieeruvus toore PPG luhikestest akendest une ajal ja hingamissagedus samadest akendest, mis kirjutatakse ainult siis, kui selle luliti on sees. Samsungi kellal SpO2 kuni kord tunnis ja naha temperatuur kogu oo jooksul, kumbki oma lulitiga, vaikimisi valjas; pulss ja HRV voivad tulla ka Samsung Health Platformilt.
- **Uinakud ja ood ilma unereziimita.** Uni valjaspool pohiood kirjutatakse eraldi uneseansina, ja parast kumme liikumatut minutit langeva pulsiga salvestab kell iga minuti nagu unereziimis, kuni arkad voi avad telefoni.
- **Saastlik pulss ja kella seaded telefonist.** Pulss iga 10 sekundi jarel voi saastureziimis umbes iga 10 minuti jarel valjaspool unereziimi, ning telefonis kaart Kella seaded, mis loeb ja muudab kella seadeid.
- **Samad arvutused mis OpenVitalsis.** Mollemad rakendused annavad samadest andmetest sama maksimaalse pulsi ja sama kalorihinnangu. Imporditud treening ilma kaloriteta saab OpenVitalsi hinnangu Kehaprofiili pohjal iga spordiala jaoks, mida Compendium katab, ilma et eeldataks 70 kg.
- **Wear OS kella lisamine vajab Androidi seost.** Varem lisatud kell naitab oma olekukaardil "Seo kell".
- **Uhendatud rakendusi on raskem petta.** Hoiatus rakenduse kohta, mis kasutab OpenVitalsi nime ilma selle votmeta, puudutusi teiste rakenduste ulekatete kaudu ei arvestata ning avakuval pole kaarti rakenduse jaoks, mis soovib uhenduda.
- **Keeled.** Telefonirakenduse ekraanid on taas tolgitud koigisse kolmeteistkumnesse keelde. Kellarakendus on inglise ja saksa keeles.
- **Parandused:** Health Connecti seadistus ei kusi enam kahte luba, mida Health Connect ei maaratle ja mis ei lasknud sel kunagi loppeda.

### Portugues

- **O painel de hoje no relogio.** A app Wear OS abre com os passos e a frequencia cardiaca de hoje tal como o relogio os registou, com Start activity e Settings, onde agora esta o ecra de estado.
- **Treinos gravados no relogio.** 18 desportos com tempo, frequencia cardiaca, distancia, passos e subida, e pausa, retomar e parar. O telefone grava cada treino no Health Connect com a sua rota, as pausas e a distancia, e uma estimativa de calorias ativas a partir da frequencia cardiaca, da distancia ou do desporto, que precisa de um peso no Perfil corporal.
- **Medicoes noturnas.** Variabilidade da frequencia cardiaca a partir de janelas curtas do PPG em bruto enquanto dorme, e uma frequencia respiratoria das mesmas janelas, gravada apenas com o seu interruptor ligado. Num relogio Samsung, SpO2 no maximo uma vez por hora e a temperatura da pele durante a noite, cada uma com o seu interruptor, desligado por predefinicao; a frequencia cardiaca e a VFC tambem podem vir da Samsung Health Platform.
- **Sestas, e noites sem o modo hora de dormir.** O sono fora da noite principal e gravado como uma sessao de sono propria, e apos dez minutos parado com a frequencia cardiaca a descer, o relogio regista cada minuto como no modo hora de dormir, ate acordar ou desbloquear o telefone.
- **Frequencia cardiaca em economia, e as configuracoes do relogio a partir do telefone.** A frequencia cardiaca a cada 10 segundos ou, em economia, cerca de a cada 10 minutos fora do modo hora de dormir, e um cartao Configuracoes do relogio no telefone que le e altera as configuracoes do relogio.
- **Os mesmos calculos que o OpenVitals.** As duas apps dao a mesma frequencia cardiaca maxima e a mesma estimativa de calorias a partir dos mesmos dados. Um treino importado sem calorias recebe a estimativa do OpenVitals a partir do Perfil corporal, para cada desporto que o Compendium cobre, sem supor 70 kg.
- **Adicionar um relogio Wear OS precisa da associacao do Android.** Um relogio adicionado antes mostra "Associar relogio" no seu cartao de estado.
- **Apps ligadas e mais dificil de enganar.** Um aviso para uma app que usa o nome do OpenVitals sem a sua chave, nenhum toque atraves de sobreposicoes de outras apps e nenhum cartao no ecra inicial para uma app que pede para se ligar.
- **Idiomas.** Os ecras da app do telefone voltam a estar traduzidos nas treze linguas. A app do relogio esta em ingles e alemao.
- **Correcoes:** a configuracao do Health Connect ja nao pede duas permissoes que o Health Connect nao define, o que a impedia de terminar.

## 0.3.0 - 2026-11-10

### English

- **OpenVitals connects to OpenWatch.** Over OpenLink, a connection that never leaves the phone, the OpenVitals version after 2.16.0 shares the body profile with OpenWatch, shows your watches and scale with battery and last sync, starts a sync, and receives a watch's live heart rate while it records an activity. A silent notification is up while a watch streams for another app.
- **Connected apps.** Settings, Connected apps lists each app that asked to use OpenWatch, with Allow, Block and Forget and a switch for each thing it may do. An unknown app gets nothing until you answer; OpenVitals connects without a prompt. Each card says whether the app is in use now, when it last connected and what its recording is doing.
- **One body profile for both apps.** Birth year, sex, height and weight are kept the same in OpenWatch and OpenVitals, the newest change winning.
- **Health Connect setup lists what is missing.** The permissions not granted yet are named, with where background and history access are granted.
- **Privacy policy.** A new section on connected apps, a list of what each device writes that matches the records, and the publisher, MTU Hale, with hello@hale.ngo as contact.

### Espanol

- **OpenVitals se conecta con OpenWatch.** Mediante OpenLink, una conexion que nunca sale del telefono, la version de OpenVitals posterior a la 2.16.0 comparte el perfil corporal con OpenWatch, muestra tus relojes y la bascula con bateria y ultima sincronizacion, inicia una sincronizacion y recibe la frecuencia cardiaca en directo del reloj mientras graba una actividad. Una notificacion silenciosa permanece mientras un reloj transmite para otra app.
- **Connected apps.** Ajustes, Connected apps muestra cada app que pidio usar OpenWatch, con Allow, Block y Forget y un interruptor por cada cosa que puede hacer. Una app desconocida no recibe nada hasta que respondas; OpenVitals se conecta sin preguntar. Cada tarjeta dice si la app esta en uso ahora, cuando se conecto por ultima vez y que hace su grabacion.
- **Un perfil corporal para las dos apps.** Ano de nacimiento, sexo, altura y peso se mantienen iguales en OpenWatch y OpenVitals; gana el cambio mas reciente.
- **La configuracion de Health Connect indica lo que falta.** Los permisos aun sin conceder aparecen por su nombre, con el lugar donde se concede el acceso en segundo plano y al historial.
- **Politica de privacidad.** Una seccion nueva sobre las apps conectadas, una lista de lo que escribe cada dispositivo que coincide con los registros, y el editor, MTU Hale, con hello@hale.ngo como contacto.

### Deutsch

- **OpenVitals verbindet sich mit OpenWatch.** Ueber OpenLink, eine Verbindung, die das Telefon nie verlaesst, teilt die OpenVitals-Version nach 2.16.0 das Koerperprofil mit OpenWatch, zeigt Uhren und Waage mit Akku und letzter Synchronisierung, startet eine Synchronisierung und erhaelt die Live-Herzfrequenz der Uhr, waehrend sie eine Aktivitaet aufzeichnet. Eine stille Benachrichtigung bleibt sichtbar, solange eine Uhr fuer eine andere App uebertraegt.
- **Connected apps.** Einstellungen, Connected apps listet jede App, die OpenWatch nutzen moechte, mit Allow, Block und Forget und einem Schalter fuer alles, was sie darf. Eine unbekannte App erhaelt nichts, bis du antwortest; OpenVitals verbindet sich ohne Nachfrage. Jede Karte sagt, ob die App gerade in Verwendung ist, wann sie zuletzt verbunden war und was ihre Aufzeichnung tut.
- **Ein Koerperprofil fuer beide Apps.** Geburtsjahr, Geschlecht, Groesse und Gewicht bleiben in OpenWatch und OpenVitals gleich; die neueste Aenderung gewinnt.
- **Die Health-Connect-Einrichtung nennt, was fehlt.** Die noch nicht erteilten Berechtigungen werden benannt, mit dem Ort, an dem Hintergrund- und Verlaufszugriff erteilt werden.
- **Datenschutzerklaerung.** Ein neuer Abschnitt ueber verbundene Apps, eine Liste dessen, was jedes Geraet schreibt, passend zu den Eintraegen, und der Herausgeber, MTU Hale, mit hello@hale.ngo als Kontakt.

### Italiano

- **OpenVitals si collega a OpenWatch.** Tramite OpenLink, una connessione che non lascia mai il telefono, la versione di OpenVitals successiva alla 2.16.0 condivide il profilo corporeo con OpenWatch, mostra orologi e bilancia con batteria e ultima sincronizzazione, avvia una sincronizzazione e riceve la frequenza cardiaca in tempo reale dell'orologio mentre registra un'attivita. Una notifica silenziosa resta visibile mentre un orologio trasmette per un'altra app.
- **Connected apps.** Impostazioni, Connected apps elenca ogni app che ha chiesto di usare OpenWatch, con Allow, Block e Forget e un interruttore per ogni cosa che puo fare. Un'app sconosciuta non riceve nulla finche non rispondi; OpenVitals si collega senza chiedere. Ogni scheda dice se l'app e in uso ora, quando si e collegata l'ultima volta e cosa fa la sua registrazione.
- **Un profilo corporeo per le due app.** Anno di nascita, sesso, altezza e peso restano uguali in OpenWatch e OpenVitals; vince la modifica piu recente.
- **La configurazione di Health Connect elenca cio che manca.** I permessi non ancora concessi sono indicati per nome, con il punto in cui si concedono l'accesso in background e alla cronologia.
- **Informativa sulla privacy.** Una nuova sezione sulle app collegate, un elenco di cio che scrive ogni dispositivo che corrisponde ai record, e l'editore, MTU Hale, con hello@hale.ngo come contatto.

### Eesti

- **OpenVitals uhendub OpenWatchiga.** OpenLinki kaudu, mis ei lahku kunagi telefonist, jagab OpenVitalsi versioon parast 2.16.0 OpenWatchiga kehaprofiili, naitab kelli ja kaalu koos aku ja viimase sunkroonimisega, kaivitab sunkroonimise ning saab tegevuse salvestamise ajal kella pulsi reaalajas. Vaikne teavitus pusib seni, kuni kell teise rakenduse jaoks andmeid saadab.
- **Connected apps.** Seaded, Connected apps loetleb iga rakenduse, mis kusis OpenWatchi kasutamist, nuppudega Allow, Block ja Forget ning lulitiga iga lubatava asja jaoks. Tundmatu rakendus ei saa midagi enne, kui vastad; OpenVitals uhendub kusimata. Iga kaart utleb, kas rakendus on praegu kasutusel, millal see viimati uhendus ja mida selle salvestus teeb.
- **Uks kehaprofiil molemale rakendusele.** Sunniaasta, sugu, pikkus ja kaal pusivad OpenWatchis ja OpenVitalsis samad; voidab uusim muudatus.
- **Health Connecti seadistus loetleb puuduva.** Veel andmata load on nimetatud koos kohaga, kus antakse taustal ja ajaloole juurdepaas.
- **Privaatsuspoliitika.** Uus jaotis uhendatud rakenduste kohta, kirjetega kokku langev loetelu sellest, mida iga seade kirjutab, ning valjaandja MTU Hale kontaktiga hello@hale.ngo.

### Portugues

- **O OpenVitals liga-se ao OpenWatch.** Atraves do OpenLink, uma ligacao que nunca sai do telemovel, a versao do OpenVitals posterior a 2.16.0 partilha o perfil corporal com o OpenWatch, mostra os relogios e a balanca com bateria e ultima sincronizacao, inicia uma sincronizacao e recebe a frequencia cardiaca em direto do relogio enquanto grava uma atividade. Uma notificacao silenciosa fica visivel enquanto um relogio transmite para outra app.
- **Connected apps.** Definicoes, Connected apps lista cada app que pediu para usar o OpenWatch, com Allow, Block e Forget e um interruptor para cada coisa que pode fazer. Uma app desconhecida nao recebe nada ate responderes; o OpenVitals liga-se sem perguntar. Cada cartao diz se a app esta em uso agora, quando se ligou pela ultima vez e o que a sua gravacao esta a fazer.
- **Um perfil corporal para as duas apps.** Ano de nascimento, sexo, altura e peso mantem-se iguais no OpenWatch e no OpenVitals; ganha a alteracao mais recente.
- **A configuracao do Health Connect lista o que falta.** As permissoes ainda nao concedidas sao indicadas pelo nome, com o local onde se concede o acesso em segundo plano e ao historico.
- **Politica de privacidade.** Uma nova seccao sobre as apps ligadas, uma lista do que cada dispositivo escreve que corresponde aos registos, e o editor, MTU Hale, com hello@hale.ngo como contacto.

## 0.1.1 - 2026-11-07

### English

- **First release.** The devices half of OpenVitals as its own app: Garmin watches over Garmin's own Bluetooth protocol, Wear OS watches through the OpenWatch watch app, and the Xiaomi S400 and S400 Pro scales, all written to Health Connect. No account, no cloud, no internet permission.
