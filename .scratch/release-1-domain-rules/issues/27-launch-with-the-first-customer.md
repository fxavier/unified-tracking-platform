# 27: Launch with the first customer

**What to do:** Open production and run it for 30 days. Agents can prepare documents and run checks, but a person decides and signs.

**Blocked by:** 02 (Tracker pilot measurements); 17 (Suspend an organization); 18 (Support access); 21 (Self-hosted map of Mozambique); 24 (Backup and timed restore); 25 (Monitoring and alarms); 26 (Capacity and outage test)

**Status:** ready-for-human

**Spec:** `specification-1.2.0.md` §1.4, §8 and §15

Before any real position enters production:

- [ ] Lawyers in Mozambique and Portugal have answered §8.3 and §8.4: platform licensing, the data protection law's final text, transfer of data to the hosting region, and recording during suspension (TASK-085)
- [ ] The impact assessment is complete and the customer's processing agreement is signed (TASK-084)
- [ ] The agreement between the two companies is signed (TASK-087)
- [ ] The customer has informed its drivers, using a notice in Portuguese
- [ ] An independent security review of access between organizations found nothing serious open
- [ ] The map was compared with the customer's real routes

Launch:

- [ ] Production is created from the same Terraform modules as staging, and the user approved the apply
- [ ] Administrators use multi-factor authentication
- [ ] A restore was tested on production's own backups
- [ ] 20 entities run for 30 days, and an outage loses no positions
