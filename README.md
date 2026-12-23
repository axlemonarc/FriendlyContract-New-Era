# FRIENDLY: NEW ERA - FriendlyContracts (Paper 1.21.11, Java 21)
Needs: Vault + an economy plugin (e.g. EssentialsX).

Build: push this folder to a GitHub repo -> Actions -> build -> download the artifact.
Or with Gradle 8.14 installed: `gradle build` (jar in build/libs).

Commands: /contracts, /contracts returns, /missions
Solo Contracts: one seller, owner accepts. Public Contracts: many sellers, paid instantly.
A 10% posting fee (fee-percent) is not refunded.
Data: plugins/FriendlyContracts/contracts.yml and missions.yml (back these up).

Test on a test server first:
1. Post a contract; check money is taken.
2. Deliver with a second account; close the GUI without confirming and check items return.
3. Reject, then claim from Returns.
4. Withdraw and redeliver while the owner is inspecting; owner must not be able to accept the old one.
5. Accept with a full inventory; extras must be in Returns.
6. Restart with open contracts; nothing should be lost or doubled.
7. Missions: place then break an ore (no progress), shift-click craft bread, claim rewards.
