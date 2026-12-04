# Network Horse Race — User Manual

## Group
- Member 1: Olivia Bunch
- Member 2: [Partner name]

## Entry points
- Server: `edu.uwf.horserace.RaceServer`
- JavaFX client: `edu.uwf.horserace.HorseRaceClientApp` (client implementation assigned to partner)

## Eclipse setup and launch
1. Install JDK 21 and Eclipse with Maven support.
2. Import this folder using **File > Import > Maven > Existing Maven Projects**.
3. Run `RaceServer` using **Run As > Java Application**. The default port is `5050`.
4. Run `HorseRaceClientApp` using **Run As > Java Application**. Launch it again for each additional client window.
5. The default client destination should be `localhost:5050`. The client should allow the host and port to be changed.

## Current implementation status
- Server-side game engine, TCP server, and line protocol are implemented in this project.
- The JavaFX client files are assigned to the second group member and must be completed and integrated.
- Known limitation until client integration: the server can be exercised with a line-oriented TCP client, but the required JavaFX application is not yet complete.
- Bonus features: not implemented yet.
