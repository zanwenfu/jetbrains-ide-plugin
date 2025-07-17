package com.example.jetbrainsplugin

//Fri: fixed UI, load history, 2 prompts, decide whether to apply, partial msg, configurable

//Configurable: url, api
//Prompts: fix bug, add a feature

//Change name to autocoderover assistant
//Add apply button to each response code
//Continuous message from autocoderover

//UI
//2 API endpoints: repo url, commit code; zip n send to autocoderover
//apply the diff and highlight the change


//Fix a bug > 2 options > get response > whether to apply > Ask for user feedback
//endpoint url, auth token
//Improve the UI


//Auto open up all files changed. Cursor move to the last modified file
//Make the diff code shown as 'code'
//Animation
//before apply, check if batch is compilable
//Change the copy text to a button


//Remove every useless files [Done]
//Remove ChatGPT check [Done]
//The applied code is not highlighted properly
//Second time click fix a bug, there is a huge empty space [Done]
//Good to have: restart button
//Pausing line is add on center of message
//If user install the plugin, the server will not run [Done]
//Make it able to run on Pycharm [Done]


//Rating feature [Done]
//Try python test cases, run on real project failing test cases.
//Error messages are too long, should only extract the important one. [Done]
//reset button should be next to send, and go down button hover on the chat history. [Done]
//reset should kill all the running process. [Done]


//Build and test failures are still too much and they need to be clear and separate. [Done]
//Able to capture errors in sonarlint, and send the sonarlint report. [Done]
//Stop the listener to ACR on my side
//Send timeline and report example to Ridwan [Done]
//Display the whole message from slow to fast (suddenly display everything) [Done]
//Reset and send button should be same big [Done]

//Pausing line remove bug [Done]
//Sonar lint not show bug after stop [Done]
//Message is cut [Done]
//Sonar lint report can be clickable, and the user select specific issue, ask ACR

//"agent": "Intellij IDEA", //detect IDE
//        "repository_url": "$repoUrl",
//        "language": "Python", //detect current open file
//        "description": "$description",
//        "type": "$type",
//        "provider": "OpenAI", //dropdown menu
//        "model": "gpt-4o-2024-05-13", //dropdown
//        "keyName": "ChatGPT" //config


// Highlight too much [Done]
// Apply does not really delete the "-" [Done]
// Height is not calculated correctly again [Done]
// change the logo of plugin [Done]
// Sometimes it does not display the patch, and the pausing line is still showing
// Sonarlint should be wrapped in panels

// Send commit in the API
// Configure the local path of sonarlint
// Move baseline to the latest pushed commit
// Use git diff instead of a listener
// Sonarlint UI has some workflow bugs

