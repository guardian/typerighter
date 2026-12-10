import '../css/theme.scss';
import '../css/reset.css';
import '../css/typography.css';
import './components/icons';

import * as React from 'react';
import { createRoot } from 'react-dom/client';
import { Page } from './components/layout/Page';

// For development mode with Vite
import 'vite/modulepreload-polyfill';

let rootElem: HTMLElement | null;

rootElem = document.getElementById('rule-manager-app');
// const container = document.getElementById('app');

const root = createRoot(rootElem!);
root.render(<Page />);
