# Privatliv i Tally

> Godkendt af ejeren (opgave MO-O2, OQ-30; ændringer i afsnit 2, 3, 5 og 7 godkendt 2026-12-22, i afsnit 5
> igen 2026-12-23 og i afsnit 2 igen 2026-12-24, ordene om arkiverede lister i det (de gemte id'er og
> eksporten; opgave MO-O35) godkendt 2026-12-24, ordene om Min rækkefølge i det (opgave M2-O5) godkendt
> 2026-12-25, ordene i det om noten om, at du er blevet logget ud (opgave MO-O37), godkendt 2026-12-27, og
> ordene om listernes historik i afsnit 2, 3 og 7 (opgave M3-O10) godkendt 2026-12-27, ændringerne fra
> opgave M2-O8 i afsnit 2, 3 og 7 godkendt 2026-12-27, kommentar 8114890318 på issue 1704, og ordene i afsnit 2
> om en afvist ændring i den fortegnelse, telefonen gemmer (opgave MO-O36), godkendt 2026-12-27, kommentar
> 8133226336 på issue 1704), undtagen afsnit 10, et udkast der afventer godkendelse (opgave MO-04).
> Ikke juridisk rådgivning og ingen påstand om, at appen overholder nogen lov.
> Tekst i `[Skal bekræftes ...]` mangler stadig at blive bekræftet.
> Den engelske tekst er `privacy-en.md`; de har de samme afsnit.

## 1. Hvem står bag

Tally er en lille app til fælles lister i husstanden, lavet af Bjarke Andersen. Det er den person, der
bestemmer, hvilke data appen indsamler, og som har ansvaret for dem. Spørgsmål sendes til kontakten i afsnit 9.

## 2. Hvad Tally gemmer om dig

**Din konto** (Firebase Authentication, som Google driver):

- din e-mailadresse;
- din adgangskode, hvis du opretter dig med e-mail og adgangskode (kun Google gemmer den; den ligger aldrig i
  Tallys egen database);
- hvis du logger ind med Google: din Google-kontos id og de profiloplysninger, Google deler, når du logger ind:
  dit navn, din e-mailadresse og et link til dit profilbillede. Appen viser eller bruger ikke billedet.
  `[Skal bekræftes (MO-O5) med et rigtigt Google-login: på Firebase Auth-emulatoren (M1-67) gemmer login-posten dem
  alle og for alle login-metoder også, hvornår kontoen blev oprettet, hvornår du sidst loggede ind, og hvornår dit
  login sidst blev fornyet; MO-O2 afgør, om teksten skal nævne de tidspunkter.]`
- hvis du slår totrinsbekræftelse til: det, der skal til for at tjekke koderne fra din godkendelsesapp;
- tekniske oplysninger, som Google logger, når du logger ind, fx din IP-adresse og hvilken slags enhed eller
  browser du bruger.

**Dine data i appen** (Cloud Firestore, som Google driver):

- det navn, du selv vælger ("Dit navn"). Din husstand ser navnet, men aldrig din e-mailadresse;
- din husstand: dens navn, medlemmernes navne og roller samt invitationslinks (hvert link indeholder husstandens
  navn), indtil de bliver brugt eller trukket tilbage, eller ryddet op, efter at de er udløbet (en invitation udløber
  efter 7 dage);
- om husstandens invitationer, så ingen kan lave for mange: hvor mange der blev lavet i den seneste periode på 24 timer, hvornår perioden begyndte, og et fingeraftryk af den seneste invitations kode (et tal, der er regnet ud fra koden og ikke kan regnes tilbage til den). Det bliver liggende, når selve invitationerne er væk;
- om din plads i husstanden: hvornår du kom med, og, hvis du kom med via en invitation, invitationens kode;
- hvis du bliver fjernet fra en husstand: en kort note med dit tilfældige konto-id og tidspunktet, som gemmes, indtil
  ejerens app har gjort fjernelsen færdig;
- på din husstand, dens invitationer og dine lister: dit tilfældige konto-id (hvem der har lavet dem, og hvem der
  ejer husstanden), og hvornår hver af dem blev oprettet (for lister også, hvornår de sidst blev ændret);
- dine lister og tingene på dem: navne, "Jeg har den", årstallene på samlelister, og hvornår en ting blev tilføjet eller sidst
  ændret (og, med et tilfældigt konto-id der ikke er dit navn, af hvem; afsnit 7 siger, hvornår det fjernes);
- hvis du eller en anden sorterer en liste i hånden ("Min rækkefølge"): rækkefølgen, som de tilfældige id'er på listens
  ting, også på ting, der siden er fjernet, og hvornår Min rækkefølge først blev valgt. Den siger ikke, hvem der valgte
  den, eller hvem der flyttede hvad. Alle, der kan se listen, kan læse den, og den slettes sammen med listen. Hvis en
  ældre version af appen sletter listen, kan rækkefølgen blive liggende; så kan ingen brugere læse den;
- historikken for hver liste, også private lister: hver gang du eller en anden tilføjer, fjerner, omdøber eller ændrer
  årstal på en ting, sætter eller fjerner et flueben eller omdøber listen, gemmer Tally ændringen i en log. Den
  indeholder, hvad der blev gjort, tingens navn, hvad der stod før og efter (altså også gamle navne og fjernede ting),
  hvornår det blev gjort, om det var Fortryd eller Gentag, for en fjernet ting om den, der fjernede den, selv havde
  tilføjet den, og tidspunktet for den nyeste ændring på listen, som telefonen havde set. Hver person har sin egen log
  på en liste. Den indeholder konto-id'et på den, der lavede ændringerne, ikke navnet, og hvornår den blev startet.
  Historikken gemmes, indtil listen slettes. En slettet liste skjules med det samme, men en lang historik tager flere
  dage at slette, efterhånden som Tally åbnes; sletter en anden en liste, der har været delt, bliver historikken fra før
  delingen, indtil den, der har lavet listen, åbner Tally. I appen kan du hverken slå den fra eller slette en enkelt
  linje i den. Den bruges til Fortryd og Gentag og til loggen over ændringer (afsnit 3 siger, hvem der kan se den,
  afsnit 7 hvad der sker, når nogen ikke længere er med). Ændringer fra før appen gemte en historik er ikke med, og
  ændringer, der er lavet i en ældre version af Tally, kan mangle;
- hvilke lister du har fastgjort eller arkiveret: de listers tilfældige id'er. Ingen andre brugere kan læse dem, og de slettes sammen med din
  konto. Id'et på en liste, der er slettet, eller som du ikke længere kan se, kan blive stående indtil da.

**Eksport:** i Konto kan du vælge **Eksportér lister** for at gemme dine lister som en JSON- eller CSV-fil et sted,
du selv vælger på telefonen. Appen læser alle de lister, du kan se, også de arkiverede, og deres ting én gang for
at lave filen (det kræver en forbindelse); filen indeholder listernes navne og typer og hver tings navn, "Jeg har den" og
årstal; i JSON-filen står der også, om en liste er delt. Historikken er ikke med. Den indeholder ingen konto-id'er og ingen e-mailadresser. Tally gemmer ikke en
kopi og sender ikke filen nogen steder hen; hvad du gør med den, er op til dig.

**På din telefon:** en kopi af dine lister og af de dele af deres historik, som appen har læst, så appen også virker
uden net, og navnet på din husstand. Det hele
slettes, når du logger ud eller sletter din konto. Telefonen husker også, hvornår du sidst åbnede hver liste på den,
så listerne kan sorteres; det forlader aldrig telefonen og slettes også, når du logger ud (når du logger ud, ryddes
alle Tallys data på telefonen for din konto). Det sker også, når Firebase selv logger dig ud, og det gør Firebase,
næste gang det fornyer dit login på denne telefon (inden for cirka en time, mens Tally er åben og på nettet), efter at
kontoen er blevet slettet eller adgangskoden ændret et andet sted.
Telefonen husker også filteret Mangler eller Har, der er valgt på hver liste; det slettes på samme måde.
Den husker også, hvordan du sorterer skærmen Lister, og hvilken type lister den viser. De to valg er ikke knyttet til din konto, så de bliver på telefonen, når du logger ud eller sletter din konto; de forsvinder, når appen afinstalleres.
For at appen kan sige til, hvis en ændring ikke kunne gemmes, også efter en genstart, gemmer telefonen en kort
fortegnelse over de ændringer af dine ting, nye lister og nye listenavne, der endnu ikke er afklaret: et tilfældigt id for
ændringen, listens og tingens tilfældige id'er, og hvad ændringen skal føre til (at listen eller tingen findes, eller at
tingen er fjernet, om "Jeg har den" er sat, og, ved et nyt navn eller nye årstal, hvornår den sidst var ændret før det,
hvis appen ved det). Fortegnelsen indeholder ingen navne, årstal eller konto-id'er, og appen sender den ikke nogen steder
hen. Den gemmer kun den seneste ændring af hver liste eller ting, indtil appen er færdig med den: som regel når den er
gemt, ikke længere ønskes, eller du har fået besked om, at den ikke kunne gemmes. Der er én undtagelse: hvis en ændring
blev afvist, mens appen kørte, og appen skal give dig besked om det, markeres den som afvist og bliver liggende, også ved
siden af en senere ændring af samme liste eller ting, indtil du har fået vist beskeden, eller du sletter listen. Hele
fortegnelsen slettes på samme måde som de øvrige data, når du logger ud.

For at login-skærmen kan sige til, at du er blevet logget ud, gemmer telefonen også en kort note: at nogen er logget
ind, eller at vedkommende er blevet logget ud uden selv at logge ud eller slette kontoen på denne telefon, og om nogle
af vedkommendes ændringer endnu ikke var bekræftet som gemt og derfor kan være gået tabt. Noten indeholder intet om
kontoen eller listerne, og appen sender den ikke nogen steder hen. Den slettes, når du logger ud eller sletter din
konto på denne telefon; bliver du logget ud på en anden måde, bliver den, indtil nogen logger ind på telefonen.

Tally har ingen reklamer og **ingen brugsanalyse**: appen samler ikke statistik om, hvad du laver i den.
Slår du nedbrudsrapporter til, får Google også at vide, hvornår du bruger appen (afsnit 5).

## 3. Hvem kan se dine data

- **Du** ser dine egne lister. En liste er privat, indtil du deler den med din husstand.
- **Din husstand** ser de lister, du deler med den, dit navn og om du er ejer. Den ser aldrig din e-mailadresse.
  Medlemmer af din husstand kan også læse, hvornår du kom med, koden til den invitation, du brugte, og dit tilfældige konto-id; appen viser dem
  ikke.
- **En, der har et invitationslink** til din husstand og er logget ind i Tally, kan læse husstandens navn, det tilfældige konto-id for det medlem, der lavede invitationen, og hvornår den blev lavet og udløber, uden at blive medlem. Det gælder, indtil invitationen er brugt, trukket tilbage eller ryddet op, efter at den er udløbet. Appen viser dem kun husstandens navn.
- **Historikken for en delt liste:** alle medlemmer af din husstand, også en, der kommer med senere, kan læse, hvem der
  ændrede hvad, siden listen sidst blev delt: hvad nogen har tilføjet, fjernet og omdøbt (med det gamle navn), hvor de
  har sat eller fjernet et flueben, hvilke årstal de har ændret, hvad de har omdøbt listen fra og til, om de gjorde det
  med Fortryd eller Gentag, og dermed også hvornår de gjorde det. Appen viser dem det i listens log over ændringer med
  personens navn, dato og klokkeslæt. Den viser også et navn, når din ændring og en andens ændring af det samme støder
  sammen. Det, andre gjorde, før listen sidst blev delt, kan kun den, der har lavet listen, læse, tilbage til da listen
  blev lavet. Medlemmer kan også læse, hvornår hver persons log blev startet og lukket, også før delingen, og
  konto-id'et i den, indtil det fjernes, og hver ændring har et løbenummer, der viser cirka, hvor mange personen havde
  lavet på listen før; appen viser dem ikke. Mens en liste ikke er delt, er det kun den, der har lavet den, der kan se
  den; andre kan da højst læse deres egne ændringer, og kun indtil deres konto-id er fjernet fra dem.
- **Google** driver tjenesterne ovenfor på vegne af Tally (som "databehandler"): Google gemmer og behandler
  e-mailadresser, adgangskoder og listedata, så appen kan fungere. Appen sender ikke dine data til andre tjenester.
- **GitHub Pages**, der hoster `tally.bjarkebjarke.dk`: invitationslinks, siden til sletning og denne
  privatlivstekst (afsnit 7 beskriver sletning) er websider der. Når du åbner en af dem i en browser, ser udbyderen sidens adresse (for en
  invitation også invitationskoden) og din IP-adresse.
- **Den ansvarlige** (afsnit 1): hvis du skriver til kontakten (afsnit 9) eller beder om sletning uden appen
  (afsnit 7), får den ansvarlige din e-mailadresse og det, du skriver.

## 4. Hvor dine data ligger

- **Login (Firebase Authentication)** behandles **i USA**: Google driver kun tjenesten fra datacentre der.
- **Dine lister og din husstand (Cloud Firestore)** gemmes **i EU**, i Googles placering `eur3` (Belgien og
  Holland). Google kan behandle dem uden for EU efter egne vilkår.

## 5. Nedbrudsrapporter (kun hvis du slår dem til)

Nedbrudsrapporter er **slået fra**, indtil du slår "Send nedbrudsrapporter" til under Konto. Du kan altid slå dem
fra igen. De slås også fra, når du bliver logget ud af appen, for eksempel når du logger ud eller sletter din konto, så
hver person, der logger ind på telefonen, selv bestemmer.

Når de er slået til, og appen går ned eller holder op med at svare, sendes en rapport til Googles Firebase Crashlytics. Den viser fx, hvor i
appens kode det gik galt (nedbrudssporet), appens version, telefonmodel og Android-version, tekniske detaljer som
ledig hukommelse og lagerplads, og om telefonen er rootet, samt tilfældige id'er for installationen, så nedbrud fra
samme telefon kan samles. Appen sætter aldrig bruger-id eller egne nøgler i rapporten, så den indeholder hverken
navn, e-mailadresse eller indhold fra lister. Google gemmer nedbrudsrapporter i 90 dage.

Mens nedbrudsrapporter er slået til, får Google også en kort besked, når intet er gået galt: når du starter appen
eller vender tilbage til den efter mere end 30 minutter. Beskeden indeholder oplysninger om telefonen og dens
software (mærke, model, Android-version og systemets build-nummer), appens navn og version, telefonens indstillinger for
sprog, område og tidszone, hvilken slags netværksforbindelse du har og dit mobilselskabs kode fra SIM-kortet,
tilfældige id'er for installationen og sessionen, et sessionsnummer, tidspunktet og nogle tekniske detaljer om,
hvordan appen kører. Nedbrudsrapporter sendes på samme måde, så de kan også have disse oplysninger om telefonen med.
Google bruger beskederne til tal for, hvor stabil appen er. De indeholder intet om, hvad du laver i appen.

Når nedbrudsrapporter er slået fra, sendes der ingen nye rapporter eller beskeder. En, der allerede ventede på
telefonen på en forbindelse, da du slog dem fra, kan stadig blive sendt.

## 6. Tjek af enheden (App Check)

For at beskytte dine data mod scripts og manipulerede enheder tjekker appen med Googles **Play Integrity**, at den
kører på en ægte Android-enhed. Selve appen bliver ikke tjekket. Ved hvert tjek sender appen oplysninger om
enhedens integritet til Google, og Google svarer med et token, der gælder i en begrænset periode, og som appen viser
til Firebase. Tally bruger kun resultatet til dette tjek.

## 7. Slet din konto

**I appen:** åbn **Konto**, og vælg **Slet konto**. Du bliver måske bedt om at logge ind igen først.

- Din konto, dit navn og alle de lister, du har oprettet (private og delte, med alle tingene på dem), bliver slettet.
  Medlemmerne af din husstand mister de lister, du har delt med dem.
- Er du ejer af en husstand med andre medlemmer, beder appen dig først om at overdrage ejerskabet. Intet bliver
  slettet, før det er sket.
- Er du det sidste medlem, bliver husstanden også slettet.
- Historikken for de lister, du har oprettet, slettes sammen med dem. En lang historik tager flere dage at slette på
  grund af grænserne i den tjeneste, der gemmer den. Imens er listerne skjult for alle. Sletningen fortsætter kun, når
  du åbner Tally igen på den samme telefon en senere dag (efter at have logget ud, efter en geninstallation eller på en
  anden telefon skal du vælge **Slet konto** igen); indtil den er færdig, er resten af historikken og din konto stadig
  gemt. Den sidste dag logger du ind én gang til, og så slettes din konto.
- Det, du har gjort på andres lister, **bliver i deres historik, uden dit navn, også efter at du har slettet din
  konto**, indtil listen slettes. Det samme sker, når du forlader husstanden, bliver fjernet, eller en liste ikke
  længere er delt med dig. Dit navn forsvinder fra loggen med det samme. Når du sletter din konto i appen, fjerner appen
  dit tilfældige konto-id fra loggene på de lister, du stadig kan se. Ellers begynder appen at fjerne det, senest
  når en, der kan se listen, næste gang åbner den, og på en lang liste kan det tage nogle minutter. På en liste, ingen
  åbner, bliver det stående. Kommer du med igen, eller deles listen
  med dig igen, før det er sket, bliver det stående, indtil du selv åbner listen, eller indtil du igen er væk og en
  anden åbner den. Dine tidligere ændringer får ikke dit navn igen.
- Uden navne hænger en tidligere persons ændringer stadig sammen under et tilfældigt nummer, og det gemte viser også,
  hvornår konto-id'et blev fjernet; appen viser ingen af delene. Er der kun én, der ikke længere er med, ved de andre,
  hvem der lavede ændringerne.
- Ting, du har tilføjet til andres lister, bliver på listerne, men dit tilfældige konto-id fjernes fra dem.
  Hvis du allerede havde forladt husstanden, var blevet fjernet, eller listen ikke længere var delt med dig, kan dit
  tilfældige konto-id blive stående på en sådan ting, indtil en, der kan se listen, næste gang åbner den; så begynder
  appen at fjerne det. På en lang liste kan det tage nogle minutter; lukkes appen, før den er færdig, fortsætter den,
  næste gang en, der kan se listen, åbner den. Tingene indeholder hverken dit navn eller din e-mailadresse.
- En slettet husstand gemmes som en post uden navn og medlemmer. Den indeholder stadig det tilfældige konto-id for den sidste ejer (det skal bruges til at rydde husstanden op), hvornår husstanden blev oprettet, og, hvis den har haft invitationer, det, som afsnit 2 siger gemmes om dem. Andre id'er for folk, der ikke længere er medlemmer, fjernes fra den, når husstanden slettes, og appen begynder at fjerne dem fra tingene på listerne, når en, der kan se listen, næste gang åbner den. Dit eget navn og din e-mailadresse gemmes ikke sammen med disse id'er.
- Når en husstand slettes, slettes dens invitationer også. Bliver det afbrudt, gør appen det færdigt, næste gang den,
  der var ejer, åbner appen.

**Uden appen:** du kan også bede om at få din konto slettet på en webside på
`tally.bjarkebjarke.dk/delete-account/`.

Google sletter de resterende login-oplysninger hos sig inden for 180 dage og loggede IP-adresser efter nogle uger.

## 8. Ændringer

Teksten kan blive ændret. Den gældende udgave er den, der står på denne side.

## 9. Dine rettigheder og kontakt

*Ikke juridisk rådgivning.* Du kan bede den ansvarlige om:

- **indsigt**: at se, hvad Tally har om dig;
- **rettelse**: at få rettet det, der er forkert (dit navn kan du selv ændre under Konto);
- **sletning**: i appen eller uden den (afsnit 7);
- og du kan **klage** til Datatilsynet.

Hvorfor Tally behandler dine data: for at levere den app, du har bedt om (en aftale), og for nedbrudsrapporter dit
samtykke (afbryderen "Send nedbrudsrapporter" under Konto, afsnit 5).

Spørgsmål om dine data eller denne tekst: `tally@bjarkebjarke.dk`.

## 10. Hvis du er 13 til 17 år

`[Til godkendelse (MO-04, ejerens beslutning 7486787483): dette afsnit er et udkast, som ejeren skal godkende, ligesom
resten af teksten (MO-O2).]`

Tally er beregnet til personer på **13 år og derover**, som bor i EU eller EØS (målaldersgruppen i Google Play er 13+).
Teksten siger ikke noget om reglerne i andre lande. Er du under 13, bliver du bedt om ikke at bruge appen. Tally tjekker
ikke nogens alder og stoler derfor på, at du følger det.

- **Hvad Tally indsamler: det samme som for alle andre.** Tally indsamler de samme data fra alle brugere og behandler
  dem på samme måde (afsnit 2 til 6). Der er ingen særskilt indsamling, profil eller indstilling for brugere under 18,
  og ingen reklamer eller brugsanalyse for nogen.
- **Nedbrudsrapporter.** De er slået fra, indtil du slår dem til (afbryderen under Konto, afsnit 5). I Danmark kan du
  selv give samtykke til onlinetjenester fra 13 år; i nogle andre EU-lande er alderen højere, 14, 15 eller 16 år. For at gøre det enkelt: er du under 16, så slå kun nedbrudsrapporter til med
  en forælders eller værges ja. Tally tjekker ikke det ja og stoler på dig.
- **En forælder eller værge kan bede om sletning.** Du kan selv slette din konto i appen (afsnit 7). En forælder eller
  værge kan også skrive til `tally@bjarkebjarke.dk` (afsnit 9) og bede om, at kontoen og dens data slettes; de kan
  også bede om at bruge rettighederne i afsnit 9 (indsigt, rettelse, sletning, klage) på dine vegne. Før den ansvarlige handler, beder
  vedkommende om en måde at tjekke, at henvendelsen kommer fra kontohaverens forælder eller værge, og fortæller
  kontohaveren pr. e-mail om henvendelsen.
  `[Skal bekræftes (MO-04): hvad tjekket præcist er, og hvad kontohaveren får at vide; om samtykkealderen gælder for nedbrudsrapporter, og om
  aftalen som grundlag holder for brugere under 18.]`

_Afsnit 1 til 9 godkendt 2026-12-06; ændringer i afsnit 2, 3, 5 og 7 godkendt 2026-12-22, i afsnit 5 igen 2026-12-23 og i afsnit 2 igen 2026-12-24; ordene om arkiverede lister i afsnit 2 (de gemte id'er og eksporten; opgave MO-O35) godkendt 2026-12-24. Ordene om Min rækkefølge i afsnit 2 (opgave M2-O5) godkendt 2026-12-25. Ordene i afsnit 2 om noten om, at du er blevet logget ud (opgave MO-O37), godkendt 2026-12-27. Ordene om listernes historik i afsnit 2, 3 og 7 (opgave M3-O10) godkendt 2026-12-27. Ændringerne fra opgave M2-O8 i afsnit 2, 3 og 7 godkendt 2026-12-27 (kommentar 8114890318 på #1704). Ordene i afsnit 2 om en afvist ændring i den fortegnelse, telefonen gemmer (opgave MO-O36), godkendt 2026-12-27 (kommentar 8133226336 på #1704). Afsnit 10 afventer godkendelse._
