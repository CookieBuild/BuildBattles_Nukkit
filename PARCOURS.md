# Build Battle · choix, confidentialité et essai de départ solo

## Activation et repli

Dans le fichier du plugin BuildBattles, le paramètre YAML `game.solo-start-experiment` accepte trois valeurs.

- `control` conserve le délai solo de 15 s suivi du décompte commun de 10 ou 30 s. La première seconde de décompte tombe au passage du seuil. Une échéance déjà annoncée ne recule plus tant que le minimum reste atteint. C’est le repli si le paramètre est absent ou invalide.
- `balanced` attribue les créneaux par paires de semaines, selon le jour et l’heure de Paris. L’origine est le lundi 5 janvier 2026. Pour chaque paire et chaque heure de la semaine, un tirage déterministe à graine fixe donne une semaine courte et une semaine témoin. Une heure répétée à l’automne conserve son attribution. La file garde son attribution jusqu’à son départ ou jusqu’à ce qu’elle soit vide.
- `fast` force le créneau court pour la recette. L’échéance est à 8 s de l’inscription lorsque le joueur attend seul dans une arène prête. Elle reste soumise au rythme du serveur. Le vote, l’arrivée d’autres joueurs et les admissions tardives restent disponibles. Aucun bouton de lancement immédiat.

Le plugin lit sa configuration au démarrage. Pour le repli, remettre `control` et redémarrer à vide. Suspendre l’essai si le vote, l’entrée tardive, l’annulation ou la destination régressent, ou si les premières poses ou les parties partagées baissent.

## Mesure

Dans les journaux `[funnel]`, relier `player_data_ready new_player=true` à la première `queue_joined` BuildBattles et à `bb_queue_assigned position=1` avant toute activité. Une observation par joueur. L’affectation est collective, l’analyse des nouveaux est un sous-ensemble. Conserver édition, heure, population, soirée et incidents. `arm` vaut fast ou control, `slot` donne la date et l’heure de Paris, `online` inclut les autres mondes. Une entrée directe en cours de manche ne passe pas par la file.

- Critère principal proposé, au plus 20 % des nouveaux éligibles sans `match_started` ni entrée d’île réussie dans la première session. Conserver ceux qui se déconnectent tôt. Mesurer aussi les `queue_left` et les réservations séparées `queue_intent_joined` et `queue_intent_left`.
- Protéger la première pose (`bb_first_block`), la participation partagée (`bb_late_join`, départs à plusieurs), la galerie (`bb_gallery_result` avec statut public, private, small ou failed et nombre de blocs, -1 si inconnu), les votes (`bb_vote_result`), les seconds départs et les retours actifs de J+1 à J+7. Contrôler aussi les temps d’arène, les échecs et les comptes bruts par édition.
- Comparer par créneau et semaine complète, sans conclure sur les trois premières semaines. L’ordre de grandeur initial de 482 profils par bras suppose l’indépendance. Tenir compte du regroupement par créneau.

## Recette et données

Depuis Cookies, lancer `./gradlew :CookieDough:test :BuildBattles:test --max-workers=3` avec Java 25. Dans une copie locale, ouvrir l’accueil, faire varier les files depuis un second client puis choisir Build Battle. Vérifier `/quickplay cancel`, le second clic et les deux bras, avec et sans visiteur de passage. Vérifier l’entrée pendant la première moitié de la construction, avec au moins 120 s restantes après admission.

À 19 blocs admissibles aucune ligne. À 20 blocs, vérifier le mode privé par défaut, le choix explicite `/bb galerie on`, puis `/bb galerie off` pendant une partie. Les anciennes publications deviennent privées. La réactivation vise les créations futures. `/bb galerie list` et Mes créations dans la boussole donnent les cinq dernières, sans code pour une œuvre privée. Vérifier une panne SQL, une reconnexion et un duel sans votes, à un vote, à deux votes, à égalité et avec forfait. Une victoire en duel ordinaire exige les deux notes réciproques. Les 10 poses de participation sont distinctes des 20 blocs encore présents pour la galerie.

Aucune migration. Les tables de la migration web 0024 sont requises. Une préférence absente signifie privé pour les nouvelles captures. Les anciennes créations restent dans leur état jusqu’à une demande explicite. Les tests de formulaires sur téléphone et console complètent la recette automatisée.

## Consulter et régler la galerie depuis le lobby

Boussole → Mes créations ouvre la liste des cinq dernières créations du profil et le réglage de publication, y compris si la liste est vide. En Java, le livre indique le réglage, les cadres permettent de consulter une création et les boutons de la rangée du bas permettent de choisir la visibilité. Le formulaire Bedrock présente les mêmes actions. Une création publique affiche son adresse dans le chat, cliquable sur Java. Une création privée reste sans adresse publique.

« Tout garder privé » masque également les anciennes créations. « Publier les nouvelles » autorise les prochaines créations admissibles sans republier les anciennes. Fermer, rejeter le formulaire ou consulter une création laisse le réglage intact. En cas d’échec de lecture, réessayer depuis la boussole. Si la demande de confidentialité n’est pas confirmée, les liens sont masqués localement et le menu signale le doute. Une consultation lancée depuis le lobby ne doit pas recouvrir une partie démarrée entre-temps. En cours de partie, la commande de liste reste en lecture seule dans le chat.

### Si le joueur quitte pendant l’enregistrement

Une réponse reçue hors ligne reste en mémoire jusqu’au prochain retour dans les 24 heures, dans la limite des 512 dernières notifications en attente sur ce serveur. Une reconnexion trop brève laisse le message en attente. Après deux secondes en ligne, il est remis une fois. Le message indique si la création a été enregistrée, si le seuil manque ou si l’enregistrement reste incertain. Aucun ancien lien ni état de publication ne voyage dans la notification. « Mes créations » relit la visibilité actuelle. Les notifications en attente disparaissent lors d’un redémarrage. Les sauvegardes confirmées restent en base.
