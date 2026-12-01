<div align="center">

<img src="desktop/web/studio-icon.svg" width="76" alt="">

# Claude

**Un studio personnel pour écrire, coder et créer avec des modèles locaux.**

Claude est le nom affiché de l’application IA Locale Studio ; aucun modèle Claude d’Anthropic n’est embarqué et aucune affiliation n’est revendiquée.

[**Télécharger pour Android, Windows ou Linux**](https://github.com/anderson76389/IA-Locale-Studio/releases) · [Guide Android](android/README.md) · [Guide PC](desktop/README.md)

</div>

## Installation

Ouvre la préversion la plus récente dans **Releases**, puis déplie **Assets**.

| Appareil | Fichier à choisir | Premier lancement |
| --- | --- | --- |
| Android 8+ · ARM64 ou x86-64 | `IA-Locale-Studio.apk` | Ouvre **Choisir un modèle → Bibliothèque Hugging Face**, puis télécharge un modèle. Tu peux aussi importer ton propre GGUF. |
| Windows x64 | `IA-Locale-Studio.exe` | Place le fichier dans un dossier dédié et lance-le. Le Studio s’ouvre dans ton navigateur. |
| Linux x64 | `IA-Locale-Studio-Linux` | Exécute `chmod +x IA-Locale-Studio-Linux`, puis `./IA-Locale-Studio-Linux`. |

## Les cinq ateliers

| Atelier | Sur téléphone | Sur PC |
| --- | --- | --- |
| Texte | Conversation avec un GGUF local | Conversation avec Ollama |
| Code | Écriture et explication de code | Assistance au code avec Ollama |
| Image | Illustration vectorielle rendue en PNG, 768 × 768 | Workflow image ComfyUI |
| Vidéo | Animation H.264 de trois secondes | Workflow vidéo ComfyUI |
| Musique | Mélodie instrumentale exportable en WAV | Workflow audio ComfyUI |

**Sur Android**, le téléphone exécute le modèle sur son CPU. Le menu **☰** donne accès aux ateliers et à leur historique. Retrouve une discussion par son titre ou maintiens le doigt dessus pour la supprimer. La bibliothèque propose trois modèles pour démarrer. **Rechercher** permet aussi de parcourir les dépôts GGUF publics de Hugging Face et de choisir un fichier selon sa taille. Le téléchargement initial demande Internet. Un modèle installé fonctionne hors ligne.

**Sur PC**, installe Ollama ou ComfyUI avec les modèles correspondant aux ateliers que tu utilises. Le guide PC détaille la configuration de chaque moteur.

<p align="center"><img src="docs/interface-pc.jpg" width="820" alt="Capture de l’atelier Texte dans le navigateur sur PC"></p>

## Vérification des téléchargements

Chaque release regroupe les trois exécutables et leur fichier `SHA256SUMS.txt`. Lorsque la clé Android de publication est absente, la préversion utilise une signature de test. Android peut alors refuser une mise à jour par-dessus une ancienne installation.

[Consulter les tests Android, Windows et Linux](https://github.com/anderson76389/IA-Locale-Studio/actions/workflows/desktop.yml)

## Interface mobile

Navigation par historique, cinq ateliers accessibles dans le panneau latéral, accueil contextuel et suggestions de départ, sélecteur de modèles locaux et barre de saisie compacte. L'organisation s'inspire d'[Agora](https://github.com/newo-ether/Agora), sans embarquer son APK ni utiliser ses services. Les créations et discussions restent dans le stockage local.

## Identité visuelle

Le logo violet original est conservé sur Windows, Linux, Android et dans le navigateur. Les trois ressources originales (SVG, ICO et PNG) sont verrouillées par empreinte dans `branding/locked-icons.json` ; la CI refuse une modification accidentelle. Aucun téléchargement de logo externe. Les fichiers d’installation et identifiants d’application restent inchangés.
