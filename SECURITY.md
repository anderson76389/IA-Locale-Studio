# Sécurité de Claude

Ce dépôt contient uniquement le code et les éléments publics nécessaires aux compilations. Les modèles, conversations, données utilisateur et la clé privée Android restent hors de Git.

## Compilations et publication

- Toutes les actions externes des workflows sont verrouillées sur des SHA de commits complets ; les mises à jour Dependabot sont des propositions, jamais des fusions automatiques.
- Les tâches de compilation/test utilisent contents: read ; seule la publication des trois exécutables utilise contents: write. Le job de publication n'exécute pas de binaire compilé et ne récupère pas le code.
- Les quatre secrets de signature Android sont transmis explicitement uniquement pour une publication de main. Une empreinte du certificat public déjà en service est verrouillée ; un APK signé avec une autre clé ne peut pas être publié par le workflow normal.
- Le contrôle tests/check_repository_security.py vérifie les fichiers suivis et quelques invariants CI. Il ne prouve pas l'absence de secrets dans l'historique ou dans des copies externes.

## Réglages que le propriétaire doit contrôler sur GitHub

1. Protéger main par une règle active : pull request obligatoire, vérifications Desktop Windows-x64, Desktop Linux-x64 et android / apk obligatoires, suppression et force push interdits. Pour un propriétaire seul, ne pas imposer une approbation par une autre personne qui bloquerait toute fusion. Ne pas ajouter de dérogation générale pour les administrateurs.
2. Dans Actions > General, limiter les droits par défaut à la lecture, interdire l'approbation/création de PR par Actions et soumettre les workflows de contributeurs externes à approbation. Vérifier les règles après chaque changement de configuration.
3. Vérifier collaborateurs, accès d'applications, clés de déploiement, webhooks et secrets Actions. Révoquer les accès inutiles. Activer la double authentification du compte, sauvegarder les codes de récupération et conserver la clé de signature dans une sauvegarde chiffrée hors dépôt.
4. Activer les alertes Dependabot, le scan des secrets et la protection des pushes si disponibles sur le plan GitHub. Examiner les alertes et auditer également toutes les branches et tout l'historique localement ; une clé divulguée doit être révoquée ou renouvelée selon le service, pas seulement supprimée du dernier commit.
5. Le passage en privé nécessite de préparer la distribution des mises à jour : les versions actuelles consultent les releases publiques GitHub sans authentification. Ne pas publier de jeton privé dans les clients pour contourner cette restriction. Les clones antérieurs et éventuels forks publics ne sont pas effacés par le passage en privé.

## Signalement

Ne pas publier de secret, fichier privé ou détail exploitable dans une issue publique. Signaler les problèmes au propriétaire via un canal privé. Pour Android, ne jamais régénérer la clé de publication sans plan de migration des données ; voir docs/ANDROID_SIGNING.md.
