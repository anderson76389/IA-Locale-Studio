# Signature Android pérenne

Les APK Android ne peuvent être mis à jour par-dessus une installation que si leur identifiant et leur certificat de signature correspondent. Une clé de test créée par un runner GitHub n'est pas une identité pérenne.

## Configuration unique (propriétaire du dépôt)

Utilisez un PC de confiance avec Java (JDK 17+) et GitHub CLI (`gh`) installé. Authentifiez-vous avec le compte propriétaire du dépôt (`gh auth login`). Dans le dépôt cloné, exécutez sous PowerShell :

```powershell
.\.github\scripts\configurer-signature-android.ps1
```

Le script crée ou réutilise une clé privée locale dans `%LOCALAPPDATA%\Claude-signing` et transmet les quatre valeurs directement aux secrets Actions, sans les afficher ni les ajouter à Git. Il refuse d'écraser une configuration existante. **Conservez une copie sécurisée de la clé et de son mot de passe, hors de GitHub.** Ne partagez jamais ces fichiers.

Alternativement, configurez manuellement les secrets du dépôt :
- `IA_ANDROID_KEYSTORE_B64` : contenu du keystore encodé en Base64 ;
- `IA_ANDROID_KEYSTORE_PASSWORD` ;
- `IA_ANDROID_KEY_ALIAS` ;
- `IA_ANDROID_KEY_PASSWORD`.

[Secrets Actions du dépôt](https://github.com/anderson76389/IA-Locale-Studio/settings/secrets/actions)

Relancez ensuite le workflow Desktop depuis main. Gardez cette clé pour **toutes** les futures releases ; ne la régénérez pas à chaque compilation. La CI indique le SHA-256 du certificat public dans ses logs, sans jamais publier la clé privée.

## Anciennes installations de test

Les anciennes préversions peuvent avoir un certificat différent. Dans ce cas, l'updater bloque l'installation et Android la refuserait également. Ne désinstallez pas l'application pour contourner ce refus : cela peut effacer modèles, historique et créations. Une migration de ces données doit être préparée avant un éventuel changement de certificat. Une fois Claude installé avec la clé pérenne, les futures releases signées avec cette même clé pourront utiliser la mise à jour intégrée.
